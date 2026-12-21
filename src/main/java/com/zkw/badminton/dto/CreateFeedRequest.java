package com.zkw.badminton.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateFeedRequest {
    @NotNull(message = "userId 不能为空")
    private Long userId;

    @NotNull(message = "venueId 不能为空")
    private Long venueId;

    @NotBlank(message = "标题不能为空")
    @Size(max = 120)
    private String title;

    @NotBlank(message = "内容不能为空")
    @Size(max = 500)
    private String content;
}
