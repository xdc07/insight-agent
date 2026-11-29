package com.xiaodoucheng.insightagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("knowledge_document")
public class KnowledgeDocument {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String name;
    private String fileType;
    private Integer chunkCount;
    // 这个文档切出来的每一段在向量库里的 id，逗号隔开存着，删文档的时候按这个把向量一起删掉
    private String chunkIdsJson;
    private String status;
    private LocalDateTime createTime;
}
