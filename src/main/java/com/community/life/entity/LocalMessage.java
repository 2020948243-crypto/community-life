package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 本地消息表。
 * <p>
 * 解决的问题：秒杀在 Redis 里扣完库存后，要把订单落库并通知下游。
 * 如果直接「Redis 扣减成功 -> 发 MQ」，中间进程挂了，消息就永久丢了，
 * Redis 库存白扣，用户拿不到券。
 * <p>
 * 本地消息表的做法：Redis 扣减成功后，把「待落库」这条消息和业务动作
 * 写在同一个本地事务里（直接 insert 到这张表）。只要 DB 提交成功，
 * 消息就一定有记录，再由定时任务扫表投递，失败重试、超限进死信。
 * <p>
 * 代价是「至少一次」投递，所以消费端必须靠 message_id 唯一索引做幂等。
 */
@Data
@TableName("t_local_message")
public class LocalMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 消息状态：待投递 */
    public static final int STATUS_PENDING = 0;
    /** 消息状态：已发布到 MQ，等待消费端确认并推进到已消费 */
    public static final int STATUS_SENT = 1;
    /** 消息状态：已消费 */
    public static final int STATUS_CONSUMED = 2;
    /** 消息状态：死信，需要人工介入 */
    public static final int STATUS_DEAD = 3;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 全局唯一消息 ID，消费端据此幂等，唯一索引 uk_message_id */
    private String messageId;

    private String topic;

    /** 消息体 JSON */
    private String payload;

    /** 0待投递 1已投递 2已消费 3死信 */
    private Integer status;

    private Integer retryCount;

    /** 下次可投递时间，用于指数退避，避免失败消息把库打满 */
    private LocalDateTime nextRetryTime;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
