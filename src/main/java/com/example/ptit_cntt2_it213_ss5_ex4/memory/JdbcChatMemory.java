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

/**
 * Triển khai Persistent ChatMemory lưu trữ lịch sử hội thoại vào cơ sở dữ liệu quan hệ (MySQL/H2) qua JdbcTemplate.
 * Đảm bảo tính bền vững (Persistence) và an toàn phiên (Session Safety) trong môi trường phân tán (Multi-Pod).
 */
public class JdbcChatMemory implements ChatMemory {

    private static final Logger log = LoggerFactory.getLogger(JdbcChatMemory.class);

    private final JdbcTemplate jdbcTemplate;

    public JdbcChatMemory(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        initDatabase();
    }

    /**
     * Khởi tạo bảng lưu trữ hội thoại nếu chưa tồn tại
     */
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
            log.warn("Không thể tự động khởi tạo bảng chat_memory (có thể bảng đã tồn tại): {}", e.getMessage());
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
                log.debug("Đã lưu tin nhắn vào DB cho conversationId={}: [{}] {}", conversationId, messageType, message.getText());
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
            log.error("Lỗi khi truy vấn lịch sử chat cho conversationId={}: {}", conversationId, e.getMessage(), e);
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
        log.info("Đã xóa toàn bộ lịch sử chat của conversationId={}", conversationId);
    }

    /**
     * RowMapper ánh xạ bản ghi cơ sở dữ liệu thành đối tượng Message của Spring AI
     */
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
