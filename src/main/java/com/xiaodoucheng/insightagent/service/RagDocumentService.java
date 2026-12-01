package com.xiaodoucheng.insightagent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.KnowledgeDocument;
import com.xiaodoucheng.insightagent.mapper.KnowledgeDocumentMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@Slf4j
@Service
public class RagDocumentService {

    // 一段大约 500 个字，相邻两段重叠 50 个字，免得一句话正好被切断、检索的时候接不上
    private static final int CHUNK_SIZE = 500;
    private static final int CHUNK_OVERLAP = 50;

    private final KnowledgeDocumentMapper documentMapper;
    private final SimpleVectorStore vectorStore;
    private final Executor datasetExecutor;

    // SimpleVectorStore 内部就是一个普通 Map，两个文档同时往里加、或者一边加一边删，
    // 容易互相踩。加向量、删向量、存文件这三件事统一串行化，用一把锁守住。
    private final Object vectorLock = new Object();

    @Value("${rag.vector-store-path:./data/vector-store.json}")
    private String vectorStorePath;

    public RagDocumentService(KnowledgeDocumentMapper documentMapper, SimpleVectorStore vectorStore,
                              @Qualifier("datasetExecutor") Executor datasetExecutor) {
        this.documentMapper = documentMapper;
        this.vectorStore = vectorStore;
        this.datasetExecutor = datasetExecutor;
    }

    /**
     * 上传只做三件事：校验、把文件字节读进内存、落一条 PROCESSING 记录，然后立刻返回。
     * 切段和向量化挪到后台线程池里跑，上传大 PDF 也不会卡住请求。
     * 前端或调用方拿着返回的文档 id 轮询 status 接口看进度。
     */
    public Result upload(MultipartFile file) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        if (file == null || file.isEmpty()) {
            return Result.fail("文件为空");
        }
        String originalName = file.getOriginalFilename() == null ? "未命名" : file.getOriginalFilename();
        String lower = originalName.toLowerCase();
        String fileType;
        if (lower.endsWith(".pdf")) {
            fileType = "pdf";
        } else if (lower.endsWith(".txt")) {
            fileType = "txt";
        } else {
            return Result.fail("RAG 最小版只支持 PDF 和 txt");
        }

        // MultipartFile 背后的临时文件在请求结束后会被清掉，后台线程里不能再碰它，
        // 所以必须在当前请求线程里先把字节读出来，后台只拿字节数组干活。
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            log.error("读取上传文件失败，name={}", originalName, e);
            return Result.fail("文件读取失败");
        }

        KnowledgeDocument doc = new KnowledgeDocument();
        doc.setUserId(user.getId());
        doc.setName(originalName);
        doc.setFileType(fileType);
        doc.setChunkCount(0);
        doc.setStatus("PROCESSING");
        documentMapper.insert(doc);

        Long docId = doc.getId();
        Long userId = user.getId();
        try {
            datasetExecutor.execute(() -> processDocument(docId, userId, originalName, fileType, bytes));
        } catch (RejectedExecutionException e) {
            // 线程池队列满了就明确失败，别让这条记录永远挂在 PROCESSING。
            log.warn("RAG 处理任务被线程池拒绝，documentId={}", docId);
            markFailed(docId);
            return Result.fail("系统正忙，请稍后再上传");
        }
        return Result.ok(doc);
    }

    /** 后台处理：提取文字、切段、向量化、落状态。任何一步失败都把状态改成 FAILED。 */
    private void processDocument(Long docId, Long userId, String originalName, String fileType, byte[] bytes) {
        try {
            String text = extractText(bytes, fileType);
            if (text == null || text.isBlank()) {
                log.warn("RAG 文档没读出文字，documentId={}", docId);
                markFailed(docId);
                return;
            }
            List<String> chunks = splitText(text);
            List<Document> documents = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                Map<String, Object> metadata = new HashMap<>();
                metadata.put("userId", String.valueOf(userId));
                metadata.put("documentId", String.valueOf(docId));
                metadata.put("documentName", originalName);
                metadata.put("chunkIndex", i);
                documents.add(new Document(chunks.get(i), metadata));
            }
            synchronized (vectorLock) {
                vectorStore.add(documents);
                saveVectorStore();
            }

            List<String> ids = new ArrayList<>();
            for (Document d : documents) {
                ids.add(d.getId());
            }
            KnowledgeDocument update = new KnowledgeDocument();
            update.setId(docId);
            update.setChunkIdsJson(String.join(",", ids));
            update.setChunkCount(documents.size());
            update.setStatus("DONE");
            documentMapper.updateById(update);
            log.info("RAG 文档处理完成，documentId={}，chunkCount={}", docId, documents.size());
        } catch (Exception e) {
            log.error("RAG 文档处理失败，documentId={}", docId, e);
            markFailed(docId);
        }
    }

    private void markFailed(Long docId) {
        KnowledgeDocument update = new KnowledgeDocument();
        update.setId(docId);
        update.setStatus("FAILED");
        documentMapper.updateById(update);
    }

    /** 查单个文档的处理状态，给前端轮询用。别人的文档一律当不存在。 */
    public Result status(Long id) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        KnowledgeDocument doc = documentMapper.selectById(id);
        if (doc == null || !doc.getUserId().equals(user.getId())) {
            return Result.fail("文档不存在");
        }
        return Result.ok(doc);
    }

    public Result list() {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        List<KnowledgeDocument> list = documentMapper.selectList(
                new LambdaQueryWrapper<KnowledgeDocument>()
                        .eq(KnowledgeDocument::getUserId, user.getId())
                        .orderByDesc(KnowledgeDocument::getId));
        return Result.ok(list);
    }

    public Result delete(Long id) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        KnowledgeDocument doc = documentMapper.selectById(id);
        if (doc == null || !doc.getUserId().equals(user.getId())) {
            return Result.fail("文档不存在");
        }
        if ("PROCESSING".equals(doc.getStatus())) {
            return Result.fail("文档还在处理中，稍后再删");
        }
        if (doc.getChunkIdsJson() != null && !doc.getChunkIdsJson().isBlank()) {
            List<String> ids = List.of(doc.getChunkIdsJson().split(","));
            synchronized (vectorLock) {
                vectorStore.delete(ids);
                saveVectorStore();
            }
        }
        documentMapper.deleteById(id);
        return Result.ok();
    }

    private String extractText(byte[] bytes, String fileType) throws Exception {
        if ("txt".equals(fileType)) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        // pdf：按页读，每页是一段 Document，把每页的文字拼起来
        PagePdfDocumentReader reader = new PagePdfDocumentReader(new ByteArrayResource(bytes));
        List<Document> pages = reader.get();
        StringBuilder sb = new StringBuilder();
        for (Document page : pages) {
            if (page.getText() != null) {
                sb.append(page.getText()).append("\n");
            }
        }
        return sb.toString();
    }

    private List<String> splitText(String text) {
        List<String> chunks = new ArrayList<>();
        String cleaned = text.replace("\r\n", "\n").trim();
        int start = 0;
        while (start < cleaned.length()) {
            int end = Math.min(start + CHUNK_SIZE, cleaned.length());
            String chunk = cleaned.substring(start, end).trim();
            if (!chunk.isBlank()) {
                chunks.add(chunk);
            }
            if (end >= cleaned.length()) {
                break;
            }
            start = end - CHUNK_OVERLAP;
        }
        return chunks;
    }

    private void saveVectorStore() {
        File file = new File(vectorStorePath);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        vectorStore.save(file);
    }
}
