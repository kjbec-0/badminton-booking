package com.zkw.badminton;

import com.zkw.badminton.dto.ScrollResultDTO;
import com.zkw.badminton.entity.FeedPost;
import com.zkw.badminton.mapper.FeedPostMapper;
import com.zkw.badminton.mapper.UserFollowMapper;
import com.zkw.badminton.service.FeedService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 验证 ZSet 游标滚动分页对「同毫秒多条动态」的 offset 处理，避免漏读 / 重复读。
 */
@ExtendWith(MockitoExtension.class)
class FeedServiceScrollTest {

    private static final long T = 1_766_000_000_000L;

    @Mock FeedPostMapper feedPostMapper;
    @Mock UserFollowMapper userFollowMapper;
    @Mock StringRedisTemplate redis;
    @Mock ZSetOperations<String, String> zSet;

    private FeedService service;

    @BeforeEach
    void setUp() {
        service = new FeedService(feedPostMapper, userFollowMapper, redis);
        when(redis.opsForZSet()).thenReturn(zSet);
    }

    private static Set<ZSetOperations.TypedTuple<String>> tuples(Object... idScorePairs) {
        Set<ZSetOperations.TypedTuple<String>> set = new LinkedHashSet<>();
        for (int i = 0; i < idScorePairs.length; i += 2) {
            set.add(new DefaultTypedTuple<>(String.valueOf(idScorePairs[i]), ((Number) idScorePairs[i + 1]).doubleValue()));
        }
        return set;
    }

    private void stubPosts(long... ids) {
        List<FeedPost> posts = new ArrayList<>();
        for (long id : ids) {
            FeedPost p = new FeedPost();
            p.setId(id);
            p.setTitle("post-" + id);
            posts.add(p);
        }
        when(feedPostMapper.selectBatchIds(anyCollection())).thenReturn(posts);
    }

    @Test
    void sameMillisecondPagesAccumulateOffsetInsteadOfResetting() {
        stubPosts(5, 4, 3, 2, 1);
        when(zSet.reverseRangeByScoreWithScores(eq("feed:global"), eq(0.0), eq((double) T), eq(0L), eq(2L)))
                .thenReturn(tuples(5, T, 4, T));
        when(zSet.reverseRangeByScoreWithScores(eq("feed:global"), eq(0.0), eq((double) T), eq(2L), eq(2L)))
                .thenReturn(tuples(3, T, 2, T));
        when(zSet.reverseRangeByScoreWithScores(eq("feed:global"), eq(0.0), eq((double) T), eq(4L), eq(2L)))
                .thenReturn(tuples(1, T));

        ScrollResultDTO<FeedPost> page1 = service.scrollInbox(null, T, 0, 2);
        assertEquals(List.of(5L, 4L), ids(page1));
        assertEquals(T, page1.getMinTime());
        assertEquals(2, page1.getOffset());
        assertTrue(page1.isHasMore());

        ScrollResultDTO<FeedPost> page2 = service.scrollInbox(null, page1.getMinTime(), page1.getOffset(), 2);
        assertEquals(List.of(3L, 2L), ids(page2));
        assertEquals(4, page2.getOffset(), "整页都是同一毫秒时 offset 必须累加(2+2)，否则下一页会重复读到 3、2");

        ScrollResultDTO<FeedPost> page3 = service.scrollInbox(null, page2.getMinTime(), page2.getOffset(), 2);
        assertEquals(List.of(1L), ids(page3));
        assertFalse(page3.isHasMore());
    }

    @Test
    void mixedTimestampsOnlyCountTailItemsSharingMinTime() {
        stubPosts(9, 8, 7);
        when(zSet.reverseRangeByScoreWithScores(eq("feed:inbox:1002"), eq(0.0), eq((double) (T + 10)), eq(0L), eq(3L)))
                .thenReturn(tuples(9, T, 8, T - 1, 7, T - 1));

        ScrollResultDTO<FeedPost> page = service.scrollInbox(1002L, T + 10, 0, 3);

        assertEquals(List.of(9L, 8L, 7L), ids(page));
        assertEquals(T - 1, page.getMinTime());
        assertEquals(2, page.getOffset(), "下一页需跳过末尾 2 条同为 minTime 的数据");
    }

    @Test
    void emptyInboxReturnsEmptyResult() {
        when(zSet.reverseRangeByScoreWithScores(eq("feed:inbox:1003"), eq(0.0), eq((double) T), eq(0L), eq(10L)))
                .thenReturn(new LinkedHashSet<>());

        ScrollResultDTO<FeedPost> page = service.scrollInbox(1003L, T, 0, 10);

        assertTrue(page.getList().isEmpty());
        assertFalse(page.isHasMore());
    }

    private static List<Long> ids(ScrollResultDTO<FeedPost> page) {
        return page.getList().stream().map(FeedPost::getId).toList();
    }
}
