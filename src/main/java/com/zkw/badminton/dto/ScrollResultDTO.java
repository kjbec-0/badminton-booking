package com.zkw.badminton.dto;

import com.zkw.badminton.entity.FeedPost;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ScrollResultDTO<T> {
    private List<T> list;
    private Long minTime;
    private Integer offset;
    private boolean hasMore;

    public static ScrollResultDTO<FeedPost> empty() {
        return new ScrollResultDTO<>(List.of(), 0L, 0, false);
    }
}
