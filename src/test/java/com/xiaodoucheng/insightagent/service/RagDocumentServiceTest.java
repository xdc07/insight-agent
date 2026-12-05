package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.KnowledgeDocument;
import com.xiaodoucheng.insightagent.mapper.KnowledgeDocumentMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagDocumentServiceTest {

    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private SimpleVectorStore vectorStore;
    @Mock
    private Executor executor;

    private RagDocumentService service;

    @BeforeEach
    void setUp() {
        service = new RagDocumentService(documentMapper, vectorStore, executor);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private void login() {
        UserDTO user = new UserDTO();
        user.setId(1L);
        UserHolder.saveUser(user);
    }

    private KnowledgeDocument document(long ownerId, String status) {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setId(10L);
        document.setUserId(ownerId);
        document.setStatus(status);
        return document;
    }

    @Test
    void uploadRejectsUnauthenticatedEmptyAndUnsupportedFiles() {
        MockMultipartFile txt = new MockMultipartFile("file", "notes.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));
        assertEquals("未登录", service.upload(txt).getErrorMsg());
        login();
        assertEquals("文件为空", service.upload(null).getErrorMsg());
        MockMultipartFile pdfName = new MockMultipartFile("file", "notes.docx", "application/octet-stream",
                "hello".getBytes(StandardCharsets.UTF_8));
        assertEquals("RAG 最小版只支持 PDF 和 txt", service.upload(pdfName).getErrorMsg());
        verifyNoInteractions(documentMapper, vectorStore, executor);
    }

    @Test
    void uploadQueuesDocumentWithCurrentUser() {
        login();
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));
        doAnswer(invocation -> {
            KnowledgeDocument document = invocation.getArgument(0);
            document.setId(10L);
            return 1;
        }).when(documentMapper).insert(any(KnowledgeDocument.class));

        Result result = service.upload(file);

        assertTrue(result.getSuccess());
        KnowledgeDocument document = (KnowledgeDocument) result.getData();
        assertEquals(1L, document.getUserId());
        assertEquals("PROCESSING", document.getStatus());
        assertEquals(10L, document.getId());
        verify(executor).execute(any(Runnable.class));
        verifyNoInteractions(vectorStore);
    }

    @Test
    void uploadMarksDocumentFailedWhenQueueRejectsIt() {
        login();
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));
        doAnswer(invocation -> {
            KnowledgeDocument document = invocation.getArgument(0);
            document.setId(10L);
            return 1;
        }).when(documentMapper).insert(any(KnowledgeDocument.class));
        doThrow(new RejectedExecutionException("queue full"))
                .when(executor).execute(any(Runnable.class));

        Result result = service.upload(file);

        assertFalse(result.getSuccess());
        assertEquals("系统正忙，请稍后再上传", result.getErrorMsg());
        verify(documentMapper).updateById(org.mockito.ArgumentMatchers.<KnowledgeDocument>argThat(doc -> doc.getId().equals(10L)
                && "FAILED".equals(doc.getStatus())));
    }

    @Test
    void statusRejectsForeignDocument() {
        login();
        when(documentMapper.selectById(10L)).thenReturn(document(2L, "DONE"));

        Result result = service.status(10L);

        assertFalse(result.getSuccess());
        assertEquals("文档不存在", result.getErrorMsg());
        verifyNoInteractions(vectorStore);
    }

    @Test
    void statusReturnsOwnedDocument() {
        login();
        KnowledgeDocument document = document(1L, "DONE");
        when(documentMapper.selectById(10L)).thenReturn(document);

        Result result = service.status(10L);

        assertTrue(result.getSuccess());
        assertSame(document, result.getData());
    }

    @Test
    void deleteRejectsProcessingDocument() {
        login();
        when(documentMapper.selectById(10L)).thenReturn(document(1L, "PROCESSING"));

        Result result = service.delete(10L);

        assertFalse(result.getSuccess());
        assertEquals("文档还在处理中，稍后再删", result.getErrorMsg());
        verifyNoInteractions(vectorStore);
    }

    @Test
    void deleteRemovesOwnedDocumentWithoutVectors() {
        login();
        when(documentMapper.selectById(10L)).thenReturn(document(1L, "FAILED"));

        Result result = service.delete(10L);

        assertTrue(result.getSuccess());
        verify(documentMapper).deleteById(10L);
        verifyNoInteractions(vectorStore);
    }
}
