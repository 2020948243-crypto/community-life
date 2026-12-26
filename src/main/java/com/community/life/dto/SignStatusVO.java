package com.community.life.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SignStatusVO {

    private boolean todaySigned;

    /** 截至今天/昨天的当前连续签到天数 */
    private int streak;

    /** 本月签到天数：优先 Redis bitmap，缺失时回退 DB */
    private int monthSignedCount;

    private int points;
}
