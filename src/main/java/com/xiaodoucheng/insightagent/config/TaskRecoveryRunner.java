package com.xiaodoucheng.insightagent.config;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.xiaodoucheng.insightagent.entity.AgentTask;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.entity.Dataset;
import com.xiaodoucheng.insightagent.entity.KnowledgeDocument;
import com.xiaodoucheng.insightagent.mapper.AgentTaskMapper;
import com.xiaodoucheng.insightagent.mapper.AgentTaskStepMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetMapper;
import com.xiaodoucheng.insightagent.mapper.KnowledgeDocumentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 应用启动时的僵尸任务清理。
 *
 * 异步任务跑到一半应用重启了，线程没了，但数据库里还挂着 RUNNING / PROCESSING，
 * 用户那边会一直看到"执行中"，永远等不到结果。
 * 启动时把这些没人执行的记录统一标成 FAILED 并写明原因，用户重新发起一次即可。
 * 恢复执行（断点续跑）成本高很多，最小版先做"明确失败"，不做假装还在跑。
 */
@Slf4j
@Component
public class TaskRecoveryRunner implements ApplicationRunner {

    private static final String INTERRUPTED_MSG = "应用重启，任务已中断，请重新发起";

    private final AgentTaskMapper agentTaskMapper;
    private final AgentTaskStepMapper agentTaskStepMapper;
    private final KnowledgeDocumentMapper knowledgeDocumentMapper;
    private final DatasetMapper datasetMapper;

    public TaskRecoveryRunner(AgentTaskMapper agentTaskMapper, AgentTaskStepMapper agentTaskStepMapper,
                              KnowledgeDocumentMapper knowledgeDocumentMapper, DatasetMapper datasetMapper) {
        this.agentTaskMapper = agentTaskMapper;
        this.agentTaskStepMapper = agentTaskStepMapper;
        this.knowledgeDocumentMapper = knowledgeDocumentMapper;
        this.datasetMapper = datasetMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        LocalDateTime now = LocalDateTime.now();

        int steps = agentTaskStepMapper.update(null, new LambdaUpdateWrapper<AgentTaskStep>()
                .in(AgentTaskStep::getStatus, "RUNNING", "PENDING")
                .set(AgentTaskStep::getStatus, "FAILED")
                .set(AgentTaskStep::getErrorMessage, INTERRUPTED_MSG)
                .set(AgentTaskStep::getFinishTime, now));

        int tasks = agentTaskMapper.update(null, new LambdaUpdateWrapper<AgentTask>()
                .eq(AgentTask::getStatus, "RUNNING")
                .set(AgentTask::getStatus, "FAILED")
                .set(AgentTask::getErrorMessage, INTERRUPTED_MSG)
                .set(AgentTask::getFinishTime, now));

        int docs = knowledgeDocumentMapper.update(null, new LambdaUpdateWrapper<KnowledgeDocument>()
                .eq(KnowledgeDocument::getStatus, "PROCESSING")
                .set(KnowledgeDocument::getStatus, "FAILED"));

        int datasets = datasetMapper.update(null, new LambdaUpdateWrapper<Dataset>()
                .eq(Dataset::getStatus, "PROCESSING")
                .set(Dataset::getStatus, "FAILED"));

        if (steps + tasks + docs + datasets > 0) {
            log.warn("启动清理僵尸任务：Agent 任务 {} 个、步骤 {} 个、RAG 文档 {} 个、数据集 {} 个已标记 FAILED",
                    tasks, steps, docs, datasets);
        } else {
            log.info("启动清理僵尸任务：没有遗留的未完成任务");
        }
    }
}
