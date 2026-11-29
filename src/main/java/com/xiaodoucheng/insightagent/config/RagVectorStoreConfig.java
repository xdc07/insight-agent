package com.xiaodoucheng.insightagent.config;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.File;

/**
 * RAG 向量库：最小版用 Spring AI 自带的 SimpleVectorStore，
 * 向量存成本地一个 json 文件，应用重启之后把文件加载回来，不用每次重新切文档。
 * 后面想换成正经向量库（比如 PGVector），只换这个配置类，Service 不用动。
 */
@Configuration
public class RagVectorStoreConfig {

    @Value("${rag.vector-store-path:./data/vector-store.json}")
    private String vectorStorePath;

    @Bean
    public SimpleVectorStore vectorStore(EmbeddingModel embeddingModel) {
        SimpleVectorStore vectorStore = SimpleVectorStore.builder(embeddingModel).build();
        File file = new File(vectorStorePath);
        if (file.exists()) {
            vectorStore.load(file);
        }
        return vectorStore;
    }
}
