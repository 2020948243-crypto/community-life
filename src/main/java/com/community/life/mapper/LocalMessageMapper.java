package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.LocalMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface LocalMessageMapper extends BaseMapper<LocalMessage> {

    /**
     * 扫待投递的消息。
     * 走 idx_msg_retry(status, next_retry_time)，status 放前面是因为选择性差、
     * 但配合 next_retry_time 的范围扫描能走索引的最左前缀。
     */
    @Select("select * from t_local_message "
            + "where status = 0 and next_retry_time <= #{now} "
            + "order by id limit #{limit}")
    List<LocalMessage> selectPending(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /**
     * 推进消息状态，带 status CAS 条件。
     * 目的是防止定时任务多实例部署时同一条消息被两个实例同时处理。
     */
    @Update("update t_local_message set status = #{toStatus}, update_time = now() "
            + "where id = #{id} and status = #{fromStatus}")
    int casStatus(@Param("id") Long id,
                  @Param("fromStatus") int fromStatus,
                  @Param("toStatus") int toStatus);

    /**
     * 投递失败：状态退回待投递，重试次数 +1，下次可投递时间按指数退避延后。
     * 退避的意义：下游挂了的时候，不重试会丢消息，等间隔重试会把下游压死。
     * <p>
     * 这里把 status 重置回 0 是必须的 —— 不重置就永远卡在「已投递」，
     * 扫表任务再也捞不到这条消息，等于悄悄丢了。
     */
    @Update("update t_local_message set status = 0, retry_count = retry_count + 1, "
            + "next_retry_time = #{nextRetryTime}, update_time = now() "
            + "where id = #{id}")
    int markRetry(@Param("id") Long id, @Param("nextRetryTime") LocalDateTime nextRetryTime);

    /** 超过最大重试次数，打入死信，不再自动重试（留给人工或补偿任务） */
    @Update("update t_local_message set status = 3, update_time = now() where id = #{id}")
    int markDead(@Param("id") Long id);

    /** 按消息业务 ID 查记录，消费端用于判重与决定是否进入死信 */
    @Select("select * from t_local_message where message_id = #{messageId}")
    LocalMessage selectByMessageId(@Param("messageId") String messageId);

    /**
     * 按 message_id 推进状态，带 status CAS。
     * 消费端 ack 前用它把 1(已发布) 推进到 2(已消费)，重复投递时先查状态避免重复处理。
     */
    @Update("update t_local_message set status = #{toStatus}, update_time = now() "
            + "where message_id = #{messageId} and status = #{fromStatus}")
    int casStatusByMessageId(@Param("messageId") String messageId,
                             @Param("fromStatus") int fromStatus,
                             @Param("toStatus") int toStatus);

    /** 按 message_id 回退到待投递并累加 retry_count，用于消费失败/发布失败/卡住回收 */
    @Update("update t_local_message set status = 0, retry_count = retry_count + 1, "
            + "next_retry_time = #{nextRetryTime}, update_time = now() "
            + "where message_id = #{messageId}")
    int markRetryByMessageId(@Param("messageId") String messageId,
                             @Param("nextRetryTime") LocalDateTime nextRetryTime);

    /** 按 message_id 打入死信 */
    @Update("update t_local_message set status = 3, update_time = now() where message_id = #{messageId}")
    int markDeadByMessageId(@Param("messageId") String messageId);

    /**
     * 扫「已发布但长时间未消费」的卡住消息。
     * sent 后 60 秒仍未变成 2，说明消费者挂了/消息在 MQ 丢了/nack 后状态没回写。
     */
    @Select("select * from t_local_message "
            + "where status = 1 and update_time < #{deadline} "
            + "order by id limit #{limit}")
    List<LocalMessage> selectStuckSent(@Param("deadline") LocalDateTime deadline,
                                       @Param("limit") int limit);
}
