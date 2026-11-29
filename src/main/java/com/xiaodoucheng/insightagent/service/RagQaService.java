package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
* RAG 问答：先把问题转成向量，从向量库里找出最相关的几段文档，
* 再把这几段连同问题一起发给大模型，让模型只照着文档内容回答。
* 检索的时候按 userId 过滤，别人上传的文档查不到。
*/
@Slf4j
@Service
public class RagQaService {

// 一次取最相关的 4 段，够回答大多数问题，又不会把上下文塞太满
private static final int TOP_K = 4;
// 相似度低于这个数的段就不算相关，宁可说文档里没提到，也不能拿不相关的段硬凑答案
private static final double SIMILARITY_THRESHOLD = 0.3;

private final SimpleVectorStore vectorStore;
private final ChatClient chatClient;

public RagQaService(SimpleVectorStore vectorStore, ChatClient.Builder chatClientBuilder) {
this.vectorStore = vectorStore;
this.chatClient = chatClientBuilder.build();
}

public Result ask(String question) {
UserDTO user = UserHolder.getUser();
if (user == null) {
return Result.fail("未登录");
}
if (question == null || question.isBlank()) {
return Result.fail("问题不能为空");
}

List<Document> hits = vectorStore.similaritySearch(
SearchRequest.builder()
.query(question)
.topK(TOP_K)
.similarityThreshold(SIMILARITY_THRESHOLD)
.filterExpression("userId == '" + user.getId() + "'")
.build());

if (hits == null || hits.isEmpty()) {
Map<String, Object> data = new LinkedHashMap<>();
data.put("answer", "文档里没有提到这件事。");
data.put("sources", List.of());
return Result.ok(data);
}

StringBuilder context = new StringBuilder();
Set<String> sources = new LinkedHashSet<>();
for (Document hit: hits) {
Object name = hit.getMetadata().get("documentName");
String documentName = name == null? "未知文档": String.valueOf(name);
sources.add(documentName);
context.append("\n")
.append(hit.getText()).append("\n\n");
}

String answer;
try {
answer = chatClient.prompt()
.system("""
你是文档问答助手。回答只能依据下面给出的文档片段，不能用你自己的知识补充。
如果片段里没有提到用户问的事情，就明确回答：文档里没有提到这件事。
回答要简洁直接，不要编造片段里没有的内容。""")
.user("文档片段：\n" + context + "问题：" + question)
.call()
.content();
} catch (Exception e) {
log.error("RAG 问答调用大模型失败，userId={}", user.getId(), e);
return Result.fail("调用大模型失败：" + e.getMessage());
}

Map<String, Object> data = new LinkedHashMap<>();
data.put("answer", answer);
data.put("sources", new ArrayList<>(sources));
return Result.ok(data);
}
}
