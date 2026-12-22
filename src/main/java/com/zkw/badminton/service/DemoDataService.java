package com.zkw.badminton.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 演示数据初始化：按各场馆营业时间，为未来 N 天、每馆 M 片场地生成「1 小时 / 库存 1」的标准时段。
 * 使用 INSERT IGNORE，依赖唯一键 (venue_id, court_no, slot_date, start_hour)，可重复调用，不覆盖已有时段。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DemoDataService {

    private final JdbcTemplate jdbc;
    private final SlotService slotService;
    private final VenueService venueService;

    public Map<String, Object> init(int days, int courtsPerVenue) {
        List<Map<String, Object>> venues = jdbc.queryForList(
                "SELECT id, open_hours, price_per_hr FROM tb_venue WHERE status = 1");
        int inserted = 0;
        LocalDate today = LocalDate.now();
        for (Map<String, Object> v : venues) {
            int[] range = parseOpenHours(String.valueOf(v.get("open_hours")));
            for (int d = 0; d < days; d++) {
                LocalDate date = today.plusDays(d);
                for (int court = 1; court <= courtsPerVenue; court++) {
                    for (int h = range[0]; h < range[1]; h++) {
                        inserted += jdbc.update(
                                "INSERT IGNORE INTO tb_court_slot "
                                        + "(venue_id, court_no, slot_date, start_hour, end_hour, total_stock, stock, price) "
                                        + "VALUES (?, ?, ?, ?, ?, 1, 1, ?)",
                                v.get("id"), court, date, h, h + 1, v.get("price_per_hr"));
                    }
                }
            }
        }
        int preloaded = slotService.preloadAllSlotsToRedis();
        int geo = venueService.loadAllGeo();
        log.info("Demo data init: venues={}, newSlots={}, preloaded={}, geo={}", venues.size(), inserted, preloaded, geo);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("venues", venues.size());
        result.put("newSlots", inserted);
        result.put("preloadedSlots", preloaded);
        result.put("syncedVenues", geo);
        return result;
    }

    /** "08:30-23:00" -> [9, 23]：首个整点开始，到最后一个整点结束（开始小时区间 [9,23)）。 */
    static int[] parseOpenHours(String openHours) {
        try {
            String[] parts = openHours.split("-");
            String[] s = parts[0].trim().split(":");
            String[] e = parts[1].trim().split(":");
            int start = Integer.parseInt(s[0]) + (Integer.parseInt(s[1]) > 0 ? 1 : 0);
            int end = Integer.parseInt(e[0]);
            if (start >= end) {
                return new int[]{8, 22};
            }
            return new int[]{start, end};
        } catch (Exception ex) {
            return new int[]{8, 22};
        }
    }
}
