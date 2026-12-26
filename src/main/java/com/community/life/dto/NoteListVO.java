package com.community.life.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class NoteListVO {

    private List<NoteVO> list;

    /** 下一页游标：把本页最后一条 id 作为下一页的 lastId；没有下一页时为 null */
    private Long nextCursor;
}
