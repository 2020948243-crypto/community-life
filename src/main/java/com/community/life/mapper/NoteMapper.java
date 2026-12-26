package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.Note;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface NoteMapper extends BaseMapper<Note> {

    /**
     * 游标分页：只返回正常笔记，按 id 倒序。
     * 用 id 游标而不是 offset：避免深翻页时扫描并丢弃前 N 行，
     * 同时新增/删除不会导致翻页重复或漏数据。
     */
    @Select("<script>"
            + "select * from t_note where status = 1 "
            + "<if test='lastId != null'> and id &lt; #{lastId}</if> "
            + "order by id desc limit #{limit}"
            + "</script>")
    List<Note> selectActivePage(@Param("lastId") Long lastId, @Param("limit") int limit);

    /** 点赞计数 +1；status=1 是并发下的兜底：笔记已删时影响 0 行，调用方回滚事务 */
    @Update("update t_note set like_count = like_count + 1 where id = #{noteId} and status = 1")
    int incrementLikeCount(@Param("noteId") Long noteId);

    /** 取消点赞计数 -1；like_count > 0 防止脏数据把计数减成负数 */
    @Update("update t_note set like_count = like_count - 1 where id = #{noteId} and like_count > 0")
    int decrementLikeCount(@Param("noteId") Long noteId);

    @Update("update t_note set status = 0 where id = #{noteId} and status = 1")
    int softDelete(@Param("noteId") Long noteId);

    /**
     * 当前读点赞数：并发重复点赞撞唯一索引后，普通 select 在 REPEATABLE READ 下
     * 仍读事务开始时的旧快照（可能少 1），for update 能读到已经提交的最新计数。
     */
    @Select("select like_count from t_note where id = #{noteId} for update")
    Integer selectLikeCountForUpdate(@Param("noteId") Long noteId);
}
