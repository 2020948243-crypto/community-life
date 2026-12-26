package com.community.life.integration;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateNoteRequest;
import com.community.life.dto.NoteLikeVO;
import com.community.life.dto.NoteListVO;
import com.community.life.dto.NoteVO;
import com.community.life.service.NoteService;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NoteFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private NoteService noteService;

    @AfterEach
    void clearUserContext() {
        UserContext.clear();
    }

    @Test
    void create_thenList_cursorPaginationNoDuplicateNoMissing() {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            ids.add(createNote(1L, "笔记-" + i, "内容-" + i));
        }
        UserContext.clear();

        NoteListVO page1 = noteService.list(null, 10);
        assertThat(page1.getList()).hasSize(10);
        assertThat(page1.getNextCursor()).isNotNull();
        assertThat(page1.getList().get(0).getId()).isEqualTo(ids.get(14));
        assertThat(page1.getList().get(0).getAuthorNickname()).isEqualTo("测试用户");
        assertThat(page1.getList().get(0).getLiked()).isFalse();
        assertThat(page1.getList()).extracting(NoteVO::getContent)
                .allMatch(content -> content.length() <= 100);

        NoteListVO page2 = noteService.list(page1.getNextCursor(), 10);
        assertThat(page2.getList()).hasSize(5);
        assertThat(page2.getNextCursor()).isNull();

        Set<Long> allIds = new HashSet<>();
        page1.getList().forEach(n -> allIds.add(n.getId()));
        page2.getList().forEach(n -> allIds.add(n.getId()));
        assertThat(allIds).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(page1.getList().size() + page2.getList().size()).isEqualTo(15);
    }

    @Test
    void create_longContent_listTruncates_detailReturnsFull() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 150; i++) {
            sb.append('字');
        }
        Long id = createNote(1L, "长内容", sb.toString());
        UserContext.clear();

        NoteListVO list = noteService.list(null, 10);
        assertThat(list.getList()).hasSize(1);
        assertThat(list.getList().get(0).getContent()).hasSize(100);

        NoteVO detail = noteService.detail(id);
        assertThat(detail.getContent()).hasSize(150);
    }

    @Test
    void like_isIdempotent_unlikeIsIdempotent_andLikedFlagPerUser() {
        Long id = createNote(1L, "点赞测试", "内容");
        UserContext.set(2L, "USER");

        NoteLikeVO first = noteService.like(id);
        NoteLikeVO second = noteService.like(id);
        assertThat(first.getLikeCount()).isEqualTo(1);
        assertThat(second.getLikeCount()).isEqualTo(1);
        assertThat(noteLikeCount(id, 2L)).isEqualTo(1);
        assertThat(noteLikeCount(id, null)).isEqualTo(1);

        // 用户 2 已点赞；用户 1 未点赞；匿名 false
        assertThat(noteService.list(null, 10).getList().get(0).getLiked()).isTrue();
        assertThat(noteService.detail(id).getLiked()).isTrue();

        UserContext.set(1L, "USER");
        assertThat(noteService.list(null, 10).getList().get(0).getLiked()).isFalse();
        UserContext.clear();
        assertThat(noteService.list(null, 10).getList().get(0).getLiked()).isFalse();

        UserContext.set(2L, "USER");
        NoteLikeVO unlikeFirst = noteService.unlike(id);
        NoteLikeVO unlikeSecond = noteService.unlike(id);
        assertThat(unlikeFirst.getLikeCount()).isZero();
        assertThat(unlikeSecond.getLikeCount()).isZero();
        assertThat(noteLikeCount(id, null)).isZero();
    }

    @Test
    void like_concurrentSameUser_onlyOneRowAndCount() throws Exception {
        Long id = createNote(1L, "并发点赞", "内容");
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<NoteLikeVO>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    UserContext.set(2L, "USER");
                    try {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("start latch timeout");
                        }
                        return noteService.like(id);
                    } finally {
                        UserContext.clear();
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<NoteLikeVO> future : futures) {
                assertThat(future.get(30, TimeUnit.SECONDS).getLikeCount()).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(noteLikeCount(id, 2L)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select like_count from t_note where id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void delete_nonAuthorForbidden_adminAllowed_andDeletedHidden() {
        Long id = createNote(1L, "待删除", "内容");
        UserContext.set(2L, "USER");
        assertThatThrownBy(() -> noteService.delete(id))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(403))
                .hasMessage("无权删除该笔记");
        assertThat(noteService.detail(id)).isNotNull();

        UserContext.set(1L, "USER");
        noteService.delete(id);
        assertThat(noteService.list(null, 10).getList()).isEmpty();
        assertThatThrownBy(() -> noteService.detail(id))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(404));

        Long another = createNote(1L, "管理员删除", "内容");
        UserContext.set(3L, "ADMIN");
        noteService.delete(another);
        assertThatThrownBy(() -> noteService.detail(another))
                .isInstanceOf(BizException.class)
                .hasMessage("笔记不存在");
    }

    private Long createNote(long userId, String title, String content) {
        UserContext.set(userId, "USER");
        CreateNoteRequest req = new CreateNoteRequest();
        req.setTitle(title);
        req.setContent(content);
        req.setImages("[\"https://example.com/a.jpg\"]");
        return noteService.create(req);
    }

    private int noteLikeCount(Long noteId, Long userId) {
        if (userId == null) {
            return jdbc.queryForObject(
                    "select count(*) from t_note_like where note_id = ?",
                    Integer.class, noteId);
        }
        return jdbc.queryForObject(
                "select count(*) from t_note_like where note_id = ? and user_id = ?",
                Integer.class, noteId, userId);
    }
}
