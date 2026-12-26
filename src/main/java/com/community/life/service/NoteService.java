package com.community.life.service;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateNoteRequest;
import com.community.life.dto.NoteLikeVO;
import com.community.life.dto.NoteListVO;
import com.community.life.dto.NoteVO;
import com.community.life.entity.Note;
import com.community.life.entity.NoteLike;
import com.community.life.entity.User;
import com.community.life.mapper.NoteLikeMapper;
import com.community.life.mapper.NoteMapper;
import com.community.life.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class NoteService {

    private static final int DEFAULT_LIMIT = 10;
    private static final int MAX_LIMIT = 50;
    private static final int LIST_CONTENT_MAX_LENGTH = 100;
    private static final int STATUS_NORMAL = 1;

    private final NoteMapper noteMapper;
    private final NoteLikeMapper noteLikeMapper;
    private final UserMapper userMapper;

    public Long create(CreateNoteRequest req) {
        Long userId = UserContext.getUserId();
        Note note = new Note();
        note.setUserId(userId);
        note.setTitle(req.getTitle());
        note.setContent(req.getContent());
        note.setImages(req.getImages());
        note.setLikeCount(0);
        note.setStatus(STATUS_NORMAL);
        noteMapper.insert(note);
        return note.getId();
    }

    public NoteListVO list(Long lastId, int limit) {
        int pageSize = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        List<Note> notes = noteMapper.selectActivePage(lastId, pageSize);
        if (notes.isEmpty()) {
            return new NoteListVO(Collections.emptyList(), null);
        }

        List<Long> noteIds = notes.stream().map(Note::getId).toList();
        List<Long> authorIds = notes.stream().map(Note::getUserId).distinct().toList();
        // 一次 IN 查作者，避免逐条查 t_user
        Map<Long, User> authorMap = userMapper.selectBatchIds(authorIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        Long currentUserId = UserContext.getUserIdOrNull();
        Set<Long> likedNoteIds = new HashSet<>();
        if (currentUserId != null) {
            likedNoteIds = new HashSet<>(noteLikeMapper.selectLikedNoteIds(noteIds, currentUserId));
        }

        List<NoteVO> list = new ArrayList<>(notes.size());
        for (Note note : notes) {
            list.add(toVO(note, authorMap.get(note.getUserId()),
                    likedNoteIds.contains(note.getId()), true));
        }
        Long nextCursor = notes.size() == pageSize
                ? notes.get(notes.size() - 1).getId() : null;
        return new NoteListVO(list, nextCursor);
    }

    public NoteVO detail(Long id) {
        Note note = requireActiveNote(id);
        User author = userMapper.selectById(note.getUserId());

        Long currentUserId = UserContext.getUserIdOrNull();
        boolean liked = false;
        if (currentUserId != null) {
            liked = !noteLikeMapper.selectLikedNoteIds(List.of(id), currentUserId).isEmpty();
        }
        return toVO(note, author, liked, false);
    }

    public void delete(Long id) {
        Long userId = UserContext.getUserId();
        Note note = requireActiveNote(id);
        if (!"ADMIN".equals(UserContext.getRole())
                && !note.getUserId().equals(userId)) {
            throw new BizException(403, "无权删除该笔记");
        }
        int affected = noteMapper.softDelete(id);
        if (affected == 0) {
            throw new BizException(404, "笔记不存在");
        }
    }

    /**
     * 点赞：同一事务内先插 t_note_like，再条件更新计数。
     * 唯一索引 uk_note_like(note_id, user_id) 是防重复点赞的最终裁判，
     * 应用层查重只可能被并发击穿，所以这里直接靠 DuplicateKeyException 判幂等。
     */
    @Transactional(rollbackFor = Exception.class)
    public NoteLikeVO like(Long noteId) {
        Long userId = UserContext.getUserId();
        requireActiveNote(noteId);

        NoteLike like = new NoteLike();
        like.setNoteId(noteId);
        like.setUserId(userId);
        try {
            noteLikeMapper.insert(like);
        } catch (DuplicateKeyException e) {
            log.info("重复点赞，幂等返回 noteId={} userId={} reason={}",
                    noteId, userId, e.getMessage());
            return new NoteLikeVO(latestLikeCount(noteId));
        }

        int affected = noteMapper.incrementLikeCount(noteId);
        if (affected == 0) {
            // 笔记在点赞过程中被删除：抛异常让事务回滚刚插入的点赞行
            throw new BizException(404, "笔记不存在");
        }
        return new NoteLikeVO(latestLikeCount(noteId));
    }

    /**
     * 取消点赞：只有真正删掉一行时才减计数，删 0 行视为幂等成功。
     */
    @Transactional(rollbackFor = Exception.class)
    public NoteLikeVO unlike(Long noteId) {
        Long userId = UserContext.getUserId();
        requireActiveNote(noteId);

        int deleted = noteLikeMapper.deleteByNoteAndUser(noteId, userId);
        if (deleted == 1) {
            noteMapper.decrementLikeCount(noteId);
        }
        return new NoteLikeVO(latestLikeCount(noteId));
    }

    private Note requireActiveNote(Long noteId) {
        Note note = noteMapper.selectById(noteId);
        if (note == null || !Integer.valueOf(STATUS_NORMAL).equals(note.getStatus())) {
            throw new BizException(404, "笔记不存在");
        }
        return note;
    }

    private int latestLikeCount(Long noteId) {
        Integer latest = noteMapper.selectLikeCountForUpdate(noteId);
        return latest == null ? 0 : latest;
    }

    private NoteVO toVO(Note note, User author, boolean liked, boolean truncateContent) {
        NoteVO vo = new NoteVO();
        vo.setId(note.getId());
        vo.setTitle(note.getTitle());
        vo.setContent(truncateContent
                ? truncate(note.getContent(), LIST_CONTENT_MAX_LENGTH)
                : note.getContent());
        vo.setImages(note.getImages());
        vo.setLikeCount(note.getLikeCount());
        vo.setAuthorId(note.getUserId());
        if (author != null) {
            vo.setAuthorNickname(author.getNickname());
            vo.setAuthorAvatar(author.getAvatar());
        }
        vo.setCreateTime(note.getCreateTime());
        vo.setLiked(liked);
        return vo;
    }

    private String truncate(String content, int maxLength) {
        if (content == null || content.length() <= maxLength) {
            return content;
        }
        return content.substring(0, maxLength);
    }
}
