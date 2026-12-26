package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.NoteLike;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface NoteLikeMapper extends BaseMapper<NoteLike> {

    /** 列表页批量查当前用户点过赞的 note_id，避免逐条查询 N+1 */
    @Select("<script>"
            + "select note_id from t_note_like where user_id = #{userId} and note_id in "
            + "<foreach collection='noteIds' item='noteId' open='(' separator=',' close=')'>#{noteId}</foreach>"
            + "</script>")
    List<Long> selectLikedNoteIds(@Param("noteIds") List<Long> noteIds,
                                  @Param("userId") Long userId);

    /** 取消点赞：影响 1 行才调用计数 -1 */
    @Delete("delete from t_note_like where note_id = #{noteId} and user_id = #{userId}")
    int deleteByNoteAndUser(@Param("noteId") Long noteId, @Param("userId") Long userId);
}
