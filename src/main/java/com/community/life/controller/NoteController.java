package com.community.life.controller;

import com.community.life.common.Result;
import com.community.life.dto.CreateNoteRequest;
import com.community.life.dto.NoteLikeVO;
import com.community.life.dto.NoteListVO;
import com.community.life.dto.NoteVO;
import com.community.life.service.NoteService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/note")
@RequiredArgsConstructor
public class NoteController {

    private final NoteService noteService;

    /** 发布笔记：任意已登录角色；服务内 UserContext.getUserId() 校验登录 */
    @PostMapping
    public Result<Long> create(@Valid @RequestBody CreateNoteRequest req) {
        return Result.ok(noteService.create(req));
    }

    /** 匿名可访问；带 token 时 liked 反映当前用户是否点过赞 */
    @GetMapping("/list")
    public Result<NoteListVO> list(@RequestParam(required = false) Long lastId,
                                   @RequestParam(defaultValue = "10") int limit) {
        return Result.ok(noteService.list(lastId, limit));
    }

    @GetMapping("/{id}")
    public Result<NoteVO> detail(@PathVariable Long id) {
        return Result.ok(noteService.detail(id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        noteService.delete(id);
        return Result.ok();
    }

    @PostMapping("/{id}/like")
    public Result<NoteLikeVO> like(@PathVariable Long id) {
        return Result.ok(noteService.like(id));
    }

    @DeleteMapping("/{id}/like")
    public Result<NoteLikeVO> unlike(@PathVariable Long id) {
        return Result.ok(noteService.unlike(id));
    }
}
