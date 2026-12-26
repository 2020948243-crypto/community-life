package com.community.life.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SignInVO {

    /** 本次获得积分 */
    private int reward;

    /** 连续签到天数（含今天） */
    private int streak;

    /** 签到后总积分 */
    private int points;
}
