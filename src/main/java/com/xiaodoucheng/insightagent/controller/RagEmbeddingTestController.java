package com.xiaodoucheng.insightagent.controller;

import com.xiaodoucheng.insightagent.common.Result;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RAG 第一步的验证接口：只测 embedding 通不通，不做上传和问答。
 * GET /rag/embedding-test?text=下午三点记得吃药
 * 正常返回 dimension=1024 和前三个数字，和 PowerShell 里测出来的一类结果对得上就行。
 */
@RestController
@RequestMapping("/rag")
public class RagEmbeddingTestController {

    private final EmbeddingModel embeddingModel;

    public RagEmbeddingTestController(EmbeddingModel embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    @GetMapping("/embedding-test")
    public Result embeddingTest(@RequestParam(defaultValue = "下午三点记得吃药") String text) {
        float[] vector = embeddingModel.embed(text);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("text", text);
        data.put("dimension", vector.length);
        if (vector.length >= 3) {
            data.put("first3", new float[]{vector[0], vector[1], vector[2]});
        }
        return Result.ok(data);
    }
}
