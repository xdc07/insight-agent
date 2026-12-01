package com.xiaodoucheng.insightagent.controller;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.service.RagDocumentService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/rag/documents")
public class RagDocumentController {

    private final RagDocumentService ragDocumentService;

    public RagDocumentController(RagDocumentService ragDocumentService) {
        this.ragDocumentService = ragDocumentService;
    }

    /** 上传后立刻返回文档记录（状态 PROCESSING），切段向量化在后台跑，用 status 接口轮询。 */
    @PostMapping("/upload")
    public Result upload(@RequestParam("file") MultipartFile file) {
        return ragDocumentService.upload(file);
    }

    @GetMapping
    public Result list() {
        return ragDocumentService.list();
    }

    @GetMapping("/{id}/status")
    public Result status(@PathVariable Long id) {
        return ragDocumentService.status(id);
    }

    @DeleteMapping("/{id}")
    public Result delete(@PathVariable Long id) {
        return ragDocumentService.delete(id);
    }
}
