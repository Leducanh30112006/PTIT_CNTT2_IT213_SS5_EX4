package com.example.ptit_cntt2_it213_ss5_ex4.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private static final Map<String, Double> ROOM_RATES = Map.of(
            "STANDARD", 1000000.0,
            "DELUXE", 1800000.0,
            "SUITE", 3500000.0
    );

    @Tool(description = "Kiểm tra tính trạng còn phòng trống của khách sạn dựa trên ngày nhận phòng (checkInDate, định dạng yyyy-MM-dd), ngày trả phòng (checkOutDate, định dạng yyyy-MM-dd) và loại phòng (roomType, ví dụ: Deluxe, Standard). Trả về trạng thái và đơn giá mỗi đêm.")
    public String getRoomAvailability(String checkInDate, String checkOutDate, String roomType) {
        log.info("Gọi tool getRoomAvailability: checkIn={}, checkOut={}, roomType={}", checkInDate, checkOutDate, roomType);
        if (roomType == null || roomType.isBlank()) {
            return "Vui lòng cho biết loại phòng quý khách quan tâm (Standard, Deluxe, Suite).";
        }
        String upperType = roomType.trim().toUpperCase();
        if (!ROOM_RATES.containsKey(upperType)) {
            return "Khách sạn hiện có các loại phòng: Standard, Deluxe, Suite. Loại phòng '" + roomType + "' không tồn tại.";
        }
        double rate = ROOM_RATES.get(upperType);
        return String.format("Phòng %s đang CÒN TRỐNG từ %s đến %s. Đơn giá: %,.0f VND/đêm.", roomType, checkInDate, checkOutDate, rate);
    }

    @Tool(description = "Tính toán tổng chi phí lưu trú của khách hàng tại khách sạn. Công cụ này chỉ được gọi sau khi đã xác định được loại phòng (roomType) và tổng số ngày lưu trú thực tế của khách hàng (numberOfDays, phải lớn hơn 0).")
    public String calculateTotalPrice(String roomType, int numberOfDays) {
        log.info("Gọi tool calculateTotalPrice: roomType={}, numberOfDays={}", roomType, numberOfDays);
        if (numberOfDays <= 0) {
            return "Số ngày lưu trú không hợp lệ. Số ngày lưu trú phải lớn hơn 0.";
        }
        if (roomType == null || roomType.isBlank()) {
            return "Vui lòng cung cấp loại phòng để tính toán chi phí.";
        }
        String upperType = roomType.trim().toUpperCase();
        if (!ROOM_RATES.containsKey(upperType)) {
            return "Loại phòng '" + roomType + "' không hợp lệ.";
        }
        double rate = ROOM_RATES.get(upperType);
        double total = rate * numberOfDays;
        return String.format("Tổng chi phí cho phòng %s trong %d đêm là: %,.0f VND (Đơn giá: %,.0f VND/đêm).",
                roomType, numberOfDays, total, rate);
    }
}
