package com.xiaodoucheng.insightagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.PlanDTO;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.AgentTask;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.entity.Dataset;
import com.xiaodoucheng.insightagent.mapper.AgentTaskMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 任务总控：创建任务后丢到线程池后台执行，依次走规划、执行、汇总，
 * 最后按步骤结果统一计算任务终态。接口立刻返回 taskId，前端轮询查进度。
 */
@Slf4j
@Service
public class AgentPlanService {

    private final AgentTaskMapper taskMapper;
    private final DatasetMapper datasetMapper;
    private final AgentPlanner planner;
    private final AgentExecutor executor;
    private final AgentReporter reporter;
    private final Executor datasetExecutor;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AgentPlanService(AgentTaskMapper taskMapper, DatasetMapper datasetMapper,
                            AgentPlanner planner, AgentExecutor executor, AgentReporter reporter,
                            @Qualifier("datasetExecutor") Executor datasetExecutor) {
        this.taskMapper = taskMapper;
        this.datasetMapper = datasetMapper;
        this.planner = planner;
        this.executor = executor;
        this.reporter = reporter;
        this.datasetExecutor = datasetExecutor;
    }

    public Result createTask(Long datasetId, String question) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        if (question == null || question.isBlank()) {
            return Result.fail("问题不能为空");
        }
        Dataset dataset = datasetMapper.selectById(datasetId);
        if (dataset == null || !dataset.getUserId().equals(user.getId())) {
            return Result.fail("数据集不存在");
        }

        AgentTask task = new AgentTask();
        task.setUserId(user.getId());
        task.setDatasetId(datasetId);
        task.setQuestion(question);
        task.setStatus("RUNNING");
        task.setStartTime(LocalDateTime.now());
        taskMapper.insert(task);

        // 后台线程里 ThreadLocal 没有当前用户，把用户信息捕获下来，执行时手动塞回
        UserDTO snapshot = new UserDTO();
        snapshot.setId(user.getId());
        snapshot.setRole(user.getRole());
        Long taskId = task.getId();
        try {
            datasetExecutor.execute(() -> run(taskId, snapshot, datasetId, question));
        } catch (RejectedExecutionException e) {
            log.warn("任务 {} 入队失败", taskId, e);
            task.setStatus("FAILED");
            task.setErrorMessage("任务入队失败：系统繁忙");
            task.setFinishTime(LocalDateTime.now());
            taskMapper.updateById(task);
            return Result.fail("系统正忙，请稍后再试");
        }
        return Result.ok(taskId);
    }

    private void run(Long taskId, UserDTO user, Long datasetId, String question) {
        UserHolder.saveUser(user);
        AgentTask task = taskMapper.selectById(taskId);
        try {
            Result planResult = planner.generatePlan(datasetId, question);
            if (!Boolean.TRUE.equals(planResult.getSuccess())) {
                task.setStatus("FAILED");
                task.setErrorMessage(planResult.getErrorMsg());
                task.setFinishTime(LocalDateTime.now());
                taskMapper.updateById(task);
                return;
            }
            PlanDTO plan = (PlanDTO) planResult.getData();
            task.setGoal(plan.getGoal());
            task.setPlanJson(objectMapper.writeValueAsString(plan));
            taskMapper.updateById(task);

            List<AgentTaskStep> steps = executor.execute(taskId, datasetId, plan);
            long successCount = steps.stream().filter(s -> "SUCCESS".equals(s.getStatus())).count();

            if (successCount == 0) {
                task.setStatus("FAILED");
                task.setFinalAnswer("所有步骤都执行失败了，没能查到数据，具体原因看每一步的记录。");
            } else {
                task.setFinalAnswer(reporter.report(question, plan.getGoal(), steps));
                task.setStatus(successCount == steps.size() ? "DONE" : "PARTIAL_SUCCESS");
            }
            task.setFinishTime(LocalDateTime.now());
            taskMapper.updateById(task);
        } catch (Exception e) {
            log.error("任务 {} 执行失败", taskId, e);
            task.setStatus("FAILED");
            task.setErrorMessage("任务执行失败：" + e.getMessage());
            task.setFinishTime(LocalDateTime.now());
            taskMapper.updateById(task);
        } finally {
            UserHolder.removeUser();
        }
    }
}
