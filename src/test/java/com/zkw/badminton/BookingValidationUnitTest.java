package com.zkw.badminton;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zkw.badminton.cache.CacheClient;
import com.zkw.badminton.common.BizException;
import com.zkw.badminton.config.BookingProperties;
import com.zkw.badminton.dto.GrabBookingRequest;
import com.zkw.badminton.dto.GrabBookingResponse;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.BookingOrderMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import com.zkw.badminton.service.BookingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingValidationUnitTest {

    @Mock CourtSlotMapper courtSlotMapper;
    @Mock BookingOrderMapper bookingOrderMapper;
    @Mock BookingOrderItemMapper bookingOrderItemMapper;
    @Mock StringRedisTemplate stringRedisTemplate;
    @Mock ValueOperations<String, String> valueOperations;
    @Mock DefaultRedisScript<Long> bookingGrabScript;
    @Mock DefaultRedisScript<Long> unlockScript;
    @Mock DefaultRedisScript<Long> bookingCancelScript;
    @Mock org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    private BookingService newService(BookingProperties props) {
        return new BookingService(courtSlotMapper, bookingOrderMapper, bookingOrderItemMapper,
                stringRedisTemplate, bookingGrabScript, bookingCancelScript, unlockScript, transactionTemplate, props, java.time.Clock.systemDefaultZone());
    }

    private CourtSlot slot(long id, long venueId, int courtNo, LocalDate date, int startHour) {
        CourtSlot s = new CourtSlot();
        s.setId(id);
        s.setVenueId(venueId);
        s.setCourtNo(courtNo);
        s.setSlotDate(date);
        s.setStartHour(startHour);
        s.setEndHour(startHour + 1);
        s.setTotalStock(100);
        s.setStock(100);
        s.setPrice(BigDecimal.valueOf(80));
        return s;
    }

    @Test
    void consecutiveTwoHourSlotsShouldExecuteSingleLuaWithOrderedKeys() {
        BookingProperties props = new BookingProperties();
        BookingService service = newService(props);
        LocalDate today = LocalDate.of(2026, 12, 21);
        when(courtSlotMapper.selectBatchIds(List.of(1L, 2L)))
                .thenReturn(new java.util.ArrayList<>(List.of(
                        slot(2L, 1L, 1, today, 19),
                        slot(1L, 1L, 1, today, 18)
                )));
        when(stringRedisTemplate.execute(eq(bookingGrabScript), anyList(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        GrabBookingRequest req = new GrabBookingRequest();
        req.setUserId(1001L);
        req.setSlotIds(List.of(2L, 1L));

        GrabBookingResponse resp = service.grab(req);
        assertEquals("QUEUED", resp.getStatus());
        assertEquals(List.of(1L, 2L), resp.getSlotIds());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        verify(stringRedisTemplate).execute(eq(bookingGrabScript), keysCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(
                List.of("slot:stock:1", "slot:stock:2", "slot:booked:1", "slot:booked:2", "stream:booking:orders"),
                keysCaptor.getValue()
        );
    }

    @Test
    void nonConsecutiveSlotsShouldBeRejectedBeforeRedis() {
        BookingService service = newService(new BookingProperties());
        LocalDate today = LocalDate.of(2026, 12, 21);
        when(courtSlotMapper.selectBatchIds(List.of(1L, 3L)))
                .thenReturn(new java.util.ArrayList<>(List.of(
                        slot(1L, 1L, 1, today, 18),
                        slot(3L, 1L, 1, today, 20)
                )));

        GrabBookingRequest req = new GrabBookingRequest();
        req.setUserId(1001L);
        req.setSlotIds(List.of(1L, 3L));

        BizException ex = assertThrows(BizException.class, () -> service.grab(req));
        assertEquals(400, ex.getCode());
        verify(stringRedisTemplate, never()).execute(any(DefaultRedisScript.class), anyList(), any());
    }

    @Test
    void luaDuplicateAndSoldOutShouldThrow409() {
        BookingService service = newService(new BookingProperties());
        LocalDate today = LocalDate.of(2026, 12, 21);
        when(courtSlotMapper.selectBatchIds(List.of(1L)))
                .thenReturn(new java.util.ArrayList<>(List.of(slot(1L, 1L, 1, today, 18))));

        GrabBookingRequest req = new GrabBookingRequest();
        req.setUserId(1001L);
        req.setSlotIds(List.of(1L));

        when(stringRedisTemplate.execute(eq(bookingGrabScript), anyList(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1L);
        assertEquals(409, assertThrows(BizException.class, () -> service.grab(req)).getCode());

        when(stringRedisTemplate.execute(eq(bookingGrabScript), anyList(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(2L);
        assertEquals(409, assertThrows(BizException.class, () -> service.grab(req)).getCode());
    }

    @Test
    void cacheClientPassThroughShouldStoreEmptySentinelAndAvoidSecondDbHit() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("cache:venue:999")).thenReturn(null, "");
        CacheClient client = new CacheClient(stringRedisTemplate, new ObjectMapper(), unlockScript);
        AtomicInteger dbCalls = new AtomicInteger();

        Object first = client.queryWithPassThrough(
                "cache:venue:", 999L, String.class,
                id -> { dbCalls.incrementAndGet(); return null; },
                Duration.ofMinutes(10), Duration.ofMinutes(2)
        );
        Object second = client.queryWithPassThrough(
                "cache:venue:", 999L, String.class,
                id -> { dbCalls.incrementAndGet(); return null; },
                Duration.ofMinutes(10), Duration.ofMinutes(2)
        );

        assertNull(first);
        assertNull(second);
        assertEquals(1, dbCalls.get());
        verify(valueOperations).set(eq("cache:venue:999"), eq(""), eq(Duration.ofMinutes(2)));
    }
}
