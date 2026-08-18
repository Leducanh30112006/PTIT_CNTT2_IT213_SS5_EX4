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

    /**
     * Endpoint nhận request dạng POST JSON hỗ trợ ChatMemory theo từng phiên khách hàng
     */
    @PostMapping("/chat")
    public ChatResponse chatJson(@RequestBody ChatRequest request) {
        String effectiveConversationId = resolveConversationId(request != null ? request.conversationId() : null);
        String userMessage = (request != null && request.message() != null) ? request.message() : "";

        log.info("Xử lý POST chat request: conversationId={}, message='{}'", effectiveConversationId, userMessage);

        String botReply = this.chatClient.prompt()
                .user(userMessage)
                .advisors(advisor -> advisor.param("chat_memory_conversation_id", effectiveConversationId))
                .call()
                .content();

        return new ChatResponse(effectiveConversationId, botReply);
    }

    /**
     * Endpoint nhận request dạng GET params để kiểm thử nhanh
     */
    @GetMapping("/chat")
    public ChatResponse chatParam(
            @RequestParam(required = false) String conversationId,
            @RequestParam String message
    ) {
        String effectiveConversationId = resolveConversationId(conversationId);

        log.info("Xử lý GET chat request: conversationId={}, message='{}'", effectiveConversationId, message);

        String botReply = this.chatClient.prompt()
                .user(message)
                .advisors(advisor -> advisor.param("chat_memory_conversation_id", effectiveConversationId))
                .call()
                .content();

        return new ChatResponse(effectiveConversationId, botReply);
    }

    /**
     * Logic phòng thủ phân tách phiên chat:
     * Nếu client không gửi conversationId hoặc gửi chuỗi rỗng/khoảng trắng (lượt chat đầu tiên),
     * hệ thống tự động sinh mã UUID ngẫu nhiên làm Session ID duy nhất cho phiên hội thoại.
     */
    private String resolveConversationId(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            String newSessionId = UUID.randomUUID().toString();
            log.info("Khởi tạo session conversationId mới: {}", newSessionId);
            return newSessionId;
        }
        return conversationId.trim();
    }
}
