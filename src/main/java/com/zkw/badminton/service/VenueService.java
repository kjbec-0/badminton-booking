package com.zkw.badminton.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zkw.badminton.cache.CacheClient;
import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.config.BookingProperties;
import com.zkw.badminton.dto.NearbyVenueDTO;
import com.zkw.badminton.entity.Venue;
import com.zkw.badminton.mapper.VenueMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class VenueService {

    private final VenueMapper venueMapper;
    private final CacheClient cacheClient;
    private final StringRedisTemplate stringRedisTemplate;
    private final BookingProperties properties;

    /**
     * 查询场馆详情（互斥锁防击穿 + 空值占位防穿透）
     */
    public Venue getById(Long id) {
        return cacheClient.queryWithMutex(
                RedisKeys.VENUE_CACHE_PREFIX,
                RedisKeys.VENUE_LOCK_PREFIX,
                id,
                Venue.class,
                venueMapper::selectById,
                Duration.ofMinutes(properties.getCache().getVenueTtlMinutes()),
                Duration.ofMinutes(properties.getCache().getNullTtlMinutes()),
                Duration.ofSeconds(properties.getCache().getMutexTtlSeconds())
        );
    }

    /**
     * 查询场馆详情（空值占位防穿透版本，方便压测对比）
     */
    public Venue getByIdPassThrough(Long id) {
        return cacheClient.queryWithPassThrough(
                RedisKeys.VENUE_CACHE_PREFIX,
                id,
                Venue.class,
                venueMapper::selectById,
                Duration.ofMinutes(properties.getCache().getVenueTtlMinutes()),
                Duration.ofMinutes(properties.getCache().getNullTtlMinutes())
        );
    }

    /**
     * 将全部营业场馆经纬度同步到 Redis GEO
     */
    public int loadAllGeo() {
        List<Venue> venues = venueMapper.selectList(
                new LambdaQueryWrapper<Venue>().eq(Venue::getStatus, 1)
        );
        if (venues.isEmpty()) {
            return 0;
        }
        List<RedisGeoCommands.GeoLocation<String>> locations = venues.stream()
                .map(v -> new RedisGeoCommands.GeoLocation<>(
                        v.getId().toString(),
                        new Point(v.getLongitude().doubleValue(), v.getLatitude().doubleValue())
                ))
                .toList();
        stringRedisTemplate.opsForGeo().add(RedisKeys.VENUE_GEO_KEY, locations);
        log.info("Loaded {} venues into Redis GEO key={}", locations.size(), RedisKeys.VENUE_GEO_KEY);
        return locations.size();
    }

    /**
     * 附近场馆按 GEO 距离升序检索
     */
    public List<NearbyVenueDTO> findNearby(double longitude, double latitude, double radiusKm, int limit) {
        // Ensure GEO index is warmed at least once
        if (Boolean.FALSE.equals(stringRedisTemplate.hasKey(RedisKeys.VENUE_GEO_KEY))) {
            loadAllGeo();
        }
        Circle circle = new Circle(new Point(longitude, latitude), new Distance(radiusKm, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                .newGeoRadiusArgs()
                .includeDistance()
                .sortAscending()
                .limit(limit);

        GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                stringRedisTemplate.opsForGeo().radius(RedisKeys.VENUE_GEO_KEY, circle, args);
        if (results == null || results.getContent().isEmpty()) {
            return List.of();
        }

        List<Long> orderedIds = new ArrayList<>();
        List<Double> orderedDistMeters = new ArrayList<>();
        results.getContent().forEach(r -> {
            orderedIds.add(Long.valueOf(r.getContent().getName()));
            double km = r.getDistance() != null ? r.getDistance().getValue() : 0.0;
            orderedDistMeters.add(Math.round(km * 1000.0 * 10.0) / 10.0);
        });

        Map<Long, Venue> venueMap = venueMapper.selectBatchIds(orderedIds).stream()
                .collect(Collectors.toMap(Venue::getId, Function.identity()));

        List<NearbyVenueDTO> out = new ArrayList<>();
        for (int i = 0; i < orderedIds.size(); i++) {
            Venue v = venueMap.get(orderedIds.get(i));
            if (v != null) {
                out.add(new NearbyVenueDTO(v, orderedDistMeters.get(i)));
            }
        }
        return out;
    }
}
