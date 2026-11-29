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

@Slf4j
@Service
public class RagDocumentService {

    // 一段大约 500 个字，相邻两段重叠 50 个字，免得一句话正好被切断、检索的时候接不上
    private static final int CHUNK_SIZE = 500;
    private static final int CHUNK_OVERLAP = 50;

    private final KnowledgeDocumentMapper documentMapper;
    private final SimpleVectorStore vectorStore;

    @Value("${rag.vector-store-path:./data/vector-store.json}")
    private String vectorStorePath;

    public RagDocumentService(KnowledgeDocumentMapper documentMapper, SimpleVectorStore vectorStore) {
        this.documentMapper = documentMapper;
        this.vectorStore = vectorStore;
    }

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

        KnowledgeDocument doc = new KnowledgeDocument();
        doc.setUserId(user.getId());
        doc.setName(originalName);
        doc.setFileType(fileType);
        doc.setChunkCount(0);
        doc.setStatus("PROCESSING");
        documentMapper.insert(doc);

        try {
            String text = extractText(file, fileType);
            if (text == null || text.isBlank()) {
                doc.setStatus("FAILED");
                documentMapper.updateById(doc);
                return Result.fail("文档里没读出文字，可能是扫描版 PDF");
            }
            List<String> chunks = splitText(text);
            List<Document> documents = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                Map<String, Object> metadata = new HashMap<>();
                metadata.put("userId", String.valueOf(user.getId()));
                metadata.put("documentId", String.valueOf(doc.getId()));
                metadata.put("documentName", originalName);
                metadata.put("chunkIndex", i);
                documents.add(new Document(chunks.get(i), metadata));
            }
            vectorStore.add(documents);
            saveVectorStore();

            List<String> ids = new ArrayList<>();
            for (Document d : documents) {
                ids.add(d.getId());
            }
            doc.setChunkIdsJson(String.join(",", ids));
            doc.setChunkCount(documents.size());
            doc.setStatus("DONE");
            documentMapper.updateById(doc);
            return Result.ok(doc);
        } catch (Exception e) {
            log.error("RAG 文档处理失败，documentId={}", doc.getId(), e);
            doc.setStatus("FAILED");
            documentMapper.updateById(doc);
            return Result.fail("文档处理失败：" + e.getMessage());
        }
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
        if (doc.getChunkIdsJson() != null && !doc.getChunkIdsJson().isBlank()) {
            List<String> ids = List.of(doc.getChunkIdsJson().split(","));
            vectorStore.delete(ids);
            saveVectorStore();
        }
        documentMapper.deleteById(id);
        return Result.ok();
    }

    private String extractText(MultipartFile file, String fileType) throws Exception {
        if ("txt".equals(fileType)) {
            return new String(file.getBytes(), StandardCharsets.UTF_8);
        }
        // pdf：按页读，每页是一段 Document，把每页的文字拼起来
        PagePdfDocumentReader reader = new PagePdfDocumentReader(new ByteArrayResource(file.getBytes()));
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
