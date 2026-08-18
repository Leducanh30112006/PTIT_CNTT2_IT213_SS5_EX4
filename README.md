# BÀI 4: TÍCH HỢP - THIẾT KẾ CHATMEMORY BỀN VỮNG (PERSISTENT MEMORY) CHO BOOKING AGENT

---

## 1. Giải pháp thiết kế và phân tách phiên chat (Session Separation Architecture)

### 1.1. Phân tích nguyên nhân sự cố với InMemoryChatMemory
- **Lưu trữ cục bộ trong RAM JVM (In-Memory Isolation):** `InMemoryChatMemory` lưu trữ danh sách tin nhắn trong cấu trúc `Map<String, List<Message>>` nằm trực tiếp trong bộ nhớ heap của một process JVM đơn lẻ.
- **Sự cố mất ngữ cảnh khi phân tán (Multi-Pod Context Loss):** Khi hệ thống chạy trên cụm Kubernetes với nhiều Pods sau bộ cân bằng tải (Load Balancer - Round Robin hoặc Least Connections):
  * Lượt chat 1 của khách hàng (User: *"Tôi muốn tìm phòng Deluxe cho 2 người"*) được điều hướng tới **Pod A**. Pod A lưu thông tin này vào RAM của Pod A.
  * Lượt chat 2 (User: *"Giá phòng đó từ ngày mai là bao nhiêu?"*) bị Load Balancer phân phối tới **Pod B**. Do RAM của Pod B hoàn toàn trống, AI trên Pod B không biết "phòng đó" là phòng nào, dẫn đến hiện tượng AI bị "mất trí nhớ".
- **Sự cố mất dữ liệu khi tái khởi động (Server Restart Vulnerability):** Bất kỳ đợt rolling update hoặc restart container nào cũng xóa sạch toàn bộ lịch sử trò chuyện trong RAM.

### 1.2. Giải pháp Persistent ChatMemory với JdbcChatMemory
- **Chuyển đổi từ Stateful Application sang Stateless Application:** Chuyển toàn bộ trạng thái hội thoại (State) từ RAM của các container backend xuống tầng cơ sở dữ liệu quan hệ tập trung (**MySQL Database Cluster / Relational DB**). Các backend Pods trở thành các dịch vụ phi trạng thái (**Stateless Services**).
- **Cơ chế phân tách phiên an toàn (Session Isolation via Conversation ID):**
  * Mỗi khách hàng tương tác qua một định danh hội thoại duy nhất: `conversationId`.
  * Khách hàng gửi `conversationId` trong Request Body / Header.
  * **Lập trình phòng thủ (Defensive Session Initialization):** Nếu client không gửi `conversationId` (lần đầu tương tác) hoặc gửi chuỗi rỗng/khoảng trắng, hệ thống backend sẽ tự động sinh một mã `UUID.randomUUID().toString()` ngẫu nhiên, gán vào phiên làm việc và trả ngược về cho Client trong `ChatResponse` để Client tái sử dụng cho các lượt chat tiếp theo.
  * Khi gọi Spring AI `ChatClient`, tham số `conversationId` này được truyền vào context của `MessageChatMemoryAdvisor` qua key `"chat_memory_conversation_id"`. Advisor sẽ thực hiện truy vấn và lọc dữ liệu chính xác theo `WHERE conversation_id = ?`, đảm bảo dữ liệu của khách hàng A không bao giờ bị lộ hoặc lẫn sang khách hàng B.

---

## 2. Mã nguồn Java cấu hình và Controller (Đã tích hợp JdbcChatMemory)

### 2.1. Lớp triển khai `JdbcChatMemory.java`

```java
package com.example.ptit_cntt2_it213_ss5_ex4.memory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class JdbcChatMemory implements ChatMemory {

    private static final Logger log = LoggerFactory.getLogger(JdbcChatMemory.class);
    private final JdbcTemplate jdbcTemplate;

    public JdbcChatMemory(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        initDatabase();
    }

    private void initDatabase() {
        String sql = """
            CREATE TABLE IF NOT EXISTS chat_memory (
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                conversation_id VARCHAR(255) NOT NULL,
                message_type VARCHAR(50) NOT NULL,
                content TEXT NOT NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            );
            """;
        try {
            jdbcTemplate.execute(sql);
            log.info("Khởi tạo bảng chat_memory thành công.");
        } catch (Exception e) {
            log.warn("Bảng chat_memory đã tồn tại hoặc khởi tạo qua schema.sql: {}", e.getMessage());
        }
    }

    @Override
    public void add(String conversationId, List<Message> messages) {
        if (conversationId == null || conversationId.isBlank() || messages == null || messages.isEmpty()) {
            return;
        }
        String insertSql = "INSERT INTO chat_memory (conversation_id, message_type, content) VALUES (?, ?, ?)";
        for (Message message : messages) {
            if (message != null && message.getText() != null) {
                String messageType = message.getMessageType() != null ? message.getMessageType().name() : MessageType.USER.name();
                jdbcTemplate.update(insertSql, conversationId, messageType, message.getText());
                log.debug("Lưu tin nhắn vào DB: convId={}, type={}", conversationId, messageType);
            }
        }
    }

    @Override
    public List<Message> get(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return List.of();
        }
        String querySql = "SELECT message_type, content FROM chat_memory WHERE conversation_id = ? ORDER BY id ASC";
        try {
            return jdbcTemplate.query(querySql, new MessageRowMapper(), conversationId);
        } catch (Exception e) {
            log.error("Lỗi khi đọc lịch sử chat: convId={}", conversationId, e);
            return new ArrayList<>();
        }
    }

    @Override
    public void clear(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return;
        }
        String deleteSql = "DELETE FROM chat_memory WHERE conversation_id = ?";
        jdbcTemplate.update(deleteSql, conversationId);
        log.info("Đã xóa lịch sử chat của conversationId={}", conversationId);
    }

    private static class MessageRowMapper implements RowMapper<Message> {
        @Override
        public Message mapRow(ResultSet rs, int rowNum) throws SQLException {
            String typeStr = rs.getString("message_type");
            String content = rs.getString("content");
            if (MessageType.ASSISTANT.name().equalsIgnoreCase(typeStr)) {
                return new AssistantMessage(content);
            } else if (MessageType.SYSTEM.name().equalsIgnoreCase(typeStr)) {
                return new SystemMessage(content);
            } else {
                return new UserMessage(content);
            }
        }
    }
}
```

### 2.2. Lớp cấu hình `DatabaseChatMemoryConfig.java`

```java
package com.example.ptit_cntt2_it213_ss5_ex4.config;

import com.example.ptit_cntt2_it213_ss5_ex4.memory.JdbcChatMemory;
import com.example.ptit_cntt2_it213_ss5_ex4.service.BookingService;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
public class DatabaseChatMemoryConfig {

    @Bean
    public ChatMemory chatMemory(JdbcTemplate jdbcTemplate) {
        return new JdbcChatMemory(jdbcTemplate);
    }

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder, ChatMemory chatMemory, BookingService bookingService) {
        return builder
                .defaultSystem("""
                        Bạn là Trợ lý ảo đặt phòng thông minh của R-Hotels (AI Booking Agent).
                        Hãy hỗ trợ khách hàng kiểm tra phòng trống, tính toán chi phí lưu trú và giải đáp thắc mắc.
                        Hãy sử dụng lịch sử trò chuyện để nắm bắt thông tin người dùng đã cung cấp ở các lượt chat trước.
                        """)
                .defaultAdvisors(
                        MessageChatMemoryAdvisor.builder(chatMemory).build()
                )
                .defaultTools(bookingService)
                .build();
    }
}
```

### 2.3. Lớp REST Controller `BookingChatController.java`

```java
package com.example.ptit_cntt2_it213_ss5_ex4.controller;

import com.example.ptit_cntt2_it213_ss5_ex4.dto.ChatRequest;
import com.example.ptit_cntt2_it213_ss5_ex4.dto.ChatResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/booking")
public class BookingChatController {

    private static final Logger log = LoggerFactory.getLogger(BookingChatController.class);
    private final ChatClient chatClient;

    public BookingChatController(ChatClient chatClient) {
        this.chatClient = chatClient;
    }

    @PostMapping("/chat")
    public ChatResponse chatJson(@RequestBody ChatRequest request) {
        String effectiveConversationId = resolveConversationId(request != null ? request.conversationId() : null);
        String userMessage = (request != null && request.message() != null) ? request.message() : "";

        log.info("Nhận POST chat: conversationId={}, message='{}'", effectiveConversationId, userMessage);

        String botReply = this.chatClient.prompt()
                .user(userMessage)
                .advisors(advisor -> advisor.param("chat_memory_conversation_id", effectiveConversationId))
                .call()
                .content();

        return new ChatResponse(effectiveConversationId, botReply);
    }

    @GetMapping("/chat")
    public ChatResponse chatParam(
            @RequestParam(required = false) String conversationId,
            @RequestParam String message
    ) {
        String effectiveConversationId = resolveConversationId(conversationId);

        log.info("Nhận GET chat: conversationId={}, message='{}'", effectiveConversationId, message);

        String botReply = this.chatClient.prompt()
                .user(message)
                .advisors(advisor -> advisor.param("chat_memory_conversation_id", effectiveConversationId))
                .call()
                .content();

        return new ChatResponse(effectiveConversationId, botReply);
    }

    private String resolveConversationId(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            String newSessionId = UUID.randomUUID().toString();
            log.info("Client không truyền conversationId -> Tự động cấp Session ID mới: {}", newSessionId);
            return newSessionId;
        }
        return conversationId.trim();
    }
}
```

---

## 3. Thuyết minh kiến trúc đồng bộ dữ liệu (Data Synchronization & Scale-out Resilience)

### 3.1. Sơ đồ kiến trúc mở rộng đa Pod (Scale-out Architecture)

```text
               +----------------------------------+
               |    Client (Web / Mobile App)     |
               +----------------------------------+
                                |
                   HTTPS Request (conversationId)
                                v
               +----------------------------------+
               |  Kubernetes Ingress / Cloud LB   |
               +----------------------------------+
                     /          |          \
           Round-Robin     Load-Balancing     Routing
                   /            |            \
                  v             v             v
          +------------+  +------------+  +------------+
          | Pod A (JVM)|  | Pod B (JVM)|  | Pod C (JVM)|
          | Stateless  |  | Stateless  |  | Stateless  |
          +------------+  +------------+  +------------+
                  \             |             /
                   \            |            /
        Connection Pool (HikariCP / JdbcTemplate)
                     \          |          /
                      v         v         v
             +--------------------------------------+
             |   Central Database (MySQL Cluster)   |
             |   Table: chat_memory                 |
             |   (conversation_id, type, content)   |
             +--------------------------------------+
```

### 3.2. Cơ chế đồng bộ dữ liệu qua MessageChatMemoryAdvisor
1. **Pre-call Hook (Tải ngữ cảnh trước khi gọi LLM):**
   - Khi request của khách hàng chạm vào bất kỳ Pod nào (ví dụ Pod C), `MessageChatMemoryAdvisor` trích xuất `conversationId` từ context.
   - Advisor gọi `chatMemory.get(conversationId)`. `JdbcChatMemory` thực thi câu lệnh SQL:
     ```sql
     SELECT message_type, content FROM chat_memory WHERE conversation_id = ? ORDER BY id ASC;
     ```
   - Toàn bộ lịch sử các lượt tương tác trước đây của khách hàng được tải tức thì từ MySQL và đưa vào danh sách `messages` gửi kèm sang LLM (OpenAI/Anthropic/Gemini).
2. **Post-call Hook (Lưu trữ đồng bộ sau khi nhận phản hồi):**
   - Sau khi LLM trả về câu trả lời, `MessageChatMemoryAdvisor` tự động thu thập cặp tin nhắn: `UserMessage` vừa hỏi và `AssistantMessage` vừa sinh ra.
   - Advisor gọi `chatMemory.add(conversationId, List.of(userMsg, assistantMsg))` để thực hiện `INSERT INTO chat_memory ...`.
   - Dữ liệu được ghi bền vững (Committed) vào MySQL ngay lập tức.
3. **Ưu điểm vượt trội khi Scale-out:**
   - **Pod-Agnostic (Phi phụ thuộc máy chủ):** Dù request tiếp theo của người dùng bị Load Balancer chuyển sang Pod A, Pod B hay Pod N, Pod đó chỉ cần truy vấn MySQL với `conversationId` là có thể khôi phục 100% ngữ cảnh hội thoại một cách nhất quán.
   - **Fault-Tolerance (Chịu lỗi khởi động lại):** Khi một Pod bị crash hoặc Kubernetes thực hiện Rolling Update (hạ Pod cũ, bật Pod mới), không có bất kỳ byte dữ liệu hội thoại nào bị mất mát.
   - **Khả năng mở rộng ngang (Horizontal Scalability):** Đội ngũ vận hành có thể tự do tăng số lượng Pod từ 2 lên 50 Pods trong giờ cao điểm mà không cần cấu hình Sticky Session phức tạp ở tầng Load Balancer.
