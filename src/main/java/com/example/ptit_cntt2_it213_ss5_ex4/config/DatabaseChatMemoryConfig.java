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

    /**
     * Khởi tạo bean ChatMemory lưu trữ bền vững vào cơ sở dữ liệu quan hệ (MySQL/H2) qua JdbcTemplate
     */
    @Bean
    public ChatMemory chatMemory(JdbcTemplate jdbcTemplate) {
        return new JdbcChatMemory(jdbcTemplate);
    }

    /**
     * Cấu hình ChatClient toàn cục tích hợp MessageChatMemoryAdvisor liên kết với JdbcChatMemory
     */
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
