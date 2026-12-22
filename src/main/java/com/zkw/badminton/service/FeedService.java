package com.zkw.badminton.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.dto.CreateFeedRequest;
import com.zkw.badminton.dto.ScrollResultDTO;
import com.zkw.badminton.entity.FeedPost;
import com.zkw.badminton.entity.UserFollow;
import com.zkw.badminton.mapper.FeedPostMapper;
import com.zkw.badminton.mapper.UserFollowMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 约球动态收件箱服务：使用 Redis ZSet（score=时间戳）做游标滚动分页，规避 MySQL 深分页。
 */
@Service
@RequiredArgsConstructor
public class FeedService {

    private final FeedPostMapper feedPostMapper;
    private final UserFollowMapper userFollowMapper;
    private final StringRedisTemplate stringRedisTemplate;

    @Transactional(rollbackFor = Exception.class)
    public FeedPost publish(CreateFeedRequest req) {
        FeedPost post = new FeedPost();
        post.setUserId(req.getUserId());
        post.setVenueId(req.getVenueId());
        post.setTitle(req.getTitle());
        post.setContent(req.getContent());
        feedPostMapper.insert(post);

        double score = System.currentTimeMillis();
        String postIdStr = String.valueOf(post.getId());

        // 写入全局动态 ZSet
        stringRedisTemplate.opsForZSet().add(RedisKeys.FEED_GLOBAL_KEY, postIdStr, score);

        // 推模式：写入所有粉丝的 ZSet 收件箱
        List<UserFollow> followers = userFollowMapper.selectList(
                new LambdaQueryWrapper<UserFollow>().eq(UserFollow::getTargetId, req.getUserId())
        );
        for (UserFollow f : followers) {
            stringRedisTemplate.opsForZSet().add(RedisKeys.feedInbox(f.getUserId()), postIdStr, score);
        }
        return post;
    }

    /**
     * ZSet 收件箱游标滚动分页（ZREVRANGEBYSCORE key max 0 LIMIT offset count）
     * 正确处理相同毫秒时间戳（tie-breaking offset），避免漏读或重复。
     */
    public ScrollResultDTO<FeedPost> scrollInbox(Long userId, Long maxTime, int offset, int count) {
        String key = userId != null ? RedisKeys.feedInbox(userId) : RedisKeys.FEED_GLOBAL_KEY;
        long max = (maxTime == null || maxTime <= 0) ? System.currentTimeMillis() : maxTime;

        Set<ZSetOperations.TypedTuple<String>> tuples = stringRedisTemplate.opsForZSet()
                .reverseRangeByScoreWithScores(key, 0, max, offset, count);
        if (tuples == null || tuples.isEmpty()) {
            return ScrollResultDTO.empty();
        }

        List<Long> ids = new ArrayList<>(tuples.size());
        long minTime = 0L;
        int nextOffset = 1;
        for (ZSetOperations.TypedTuple<String> t : tuples) {
            if (t.getValue() == null || t.getScore() == null) {
                continue;
            }
            ids.add(Long.valueOf(t.getValue()));
            long ts = t.getScore().longValue();
            if (ts == minTime) {
                nextOffset++;
            } else {
                minTime = ts;
                nextOffset = 1;
            }
        }

        Map<Long, FeedPost> map = feedPostMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(FeedPost::getId, Function.identity()));
        List<FeedPost> ordered = ids.stream()
                .map(map::get)
                .filter(p -> p != null)
                .toList();

        // 同毫秒 tie-breaking：若本页全部元素的分数都等于请求游标 max（即上一页末尾同分数的元素还没翻完），
        // 下一页 offset 必须在「本次 offset」基础上累加，否则会重复读取已返回的同毫秒数据。
        if (minTime == max) {
            nextOffset += offset;
        }

        boolean hasMore = tuples.size() >= count;
        return new ScrollResultDTO<>(ordered, minTime, nextOffset, hasMore);
    }
}
