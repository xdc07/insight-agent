package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.PlanDTO;
import com.xiaodoucheng.insightagent.dto.PlanStepDTO;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.AgentTask;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.entity.Dataset;
import com.xiaodoucheng.insightagent.mapper.AgentTaskMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentPlanServiceTest {

    @Mock
    private AgentTaskMapper taskMapper;
    @Mock
    private DatasetMapper datasetMapper;
    @Mock
    private AgentPlanner planner;
    @Mock
    private AgentExecutor agentExecutor;
    @Mock
    private AgentReporter reporter;
    @Mock
    private Executor backgroundExecutor;

    private AgentPlanService service;

    @BeforeEach
    void setUp() {
        service = new AgentPlanService(taskMapper, datasetMapper, planner,
                agentExecutor, reporter, backgroundExecutor);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private void login() {
        UserDTO user = new UserDTO();
        user.setId(1L);
        user.setRole("USER");
        UserHolder.saveUser(user);
    }

    private Dataset dataset(long ownerId) {
        Dataset dataset = new Dataset();
        dataset.setId(10L);
        dataset.setUserId(ownerId);
        return dataset;
    }

    @Test
    void createTaskRejectsUnauthenticatedRequest() {
        Result result = service.createTask(10L, "统计销售额");

        assertFalse(result.getSuccess());
        assertEquals("未登录", result.getErrorMsg());
        verifyNoInteractions(datasetMapper, taskMapper, backgroundExecutor);
    }

    @Test
    void createTaskRejectsBlankQuestion() {
        login();

        Result result = service.createTask(10L, "  ");

        assertFalse(result.getSuccess());
        assertEquals("问题不能为空", result.getErrorMsg());
        verifyNoInteractions(datasetMapper, taskMapper, backgroundExecutor);
    }

    @Test
    void createTaskRejectsForeignDataset() {
        login();
        when(datasetMapper.selectById(10L)).thenReturn(dataset(2L));

        Result result = service.createTask(10L, "统计销售额");

        assertFalse(result.getSuccess());
        assertEquals("数据集不存在", result.getErrorMsg());
        verifyNoInteractions(taskMapper, backgroundExecutor);
    }

    @Test
    void createTaskMarksTaskFailedWhenQueueRejectsIt() {
        login();
        when(datasetMapper.selectById(10L)).thenReturn(dataset(1L));
        AtomicReference<AgentTask> storedTask = new AtomicReference<>();
        doAnswer(invocation -> {
            AgentTask task = invocation.getArgument(0);
            task.setId(5L);
            storedTask.set(task);
            return 1;
        }).when(taskMapper).insert(any(AgentTask.class));
        doThrow(new RejectedExecutionException("queue full"))
                .when(backgroundExecutor).execute(any(Runnable.class));

        Result result = service.createTask(10L, "统计销售额");

        assertFalse(result.getSuccess());
        assertEquals("系统正忙，请稍后再试", result.getErrorMsg());
        assertEquals("FAILED", storedTask.get().getStatus());
        assertEquals("任务入队失败：系统繁忙", storedTask.get().getErrorMessage());
        assertTrue(storedTask.get().getFinishTime() != null);
        verify(taskMapper).updateById(storedTask.get());
        verifyNoInteractions(planner, agentExecutor, reporter);
    }

    @Test
    void createTaskRunsOwnedTaskAndStoresCompletedAnswer() {
        login();
        when(datasetMapper.selectById(10L)).thenReturn(dataset(1L));
        AtomicReference<AgentTask> storedTask = new AtomicReference<>();
        doAnswer(invocation -> {
            AgentTask task = invocation.getArgument(0);
            task.setId(5L);
            storedTask.set(task);
            return 1;
        }).when(taskMapper).insert(any(AgentTask.class));
        when(taskMapper.selectById(5L)).thenAnswer(invocation -> storedTask.get());
        doAnswer(invocation -> {
            Runnable job = invocation.getArgument(0);
            job.run();
            return null;
        }).when(backgroundExecutor).execute(any(Runnable.class));
        PlanDTO plan = new PlanDTO();
        plan.setGoal("汇总销售额");
        PlanStepDTO plannedStep = new PlanStepDTO();
        plannedStep.setStepNo(1);
        plannedStep.setToolName("getDatasetOverview");
        plan.setSteps(List.of(plannedStep));
        when(planner.generatePlan(10L, "统计销售额")).thenAnswer(invocation -> {
            assertEquals(1L, UserHolder.getUser().getId());
            return Result.ok(plan);
        });
        AgentTaskStep step = new AgentTaskStep();
        step.setStatus("SUCCESS");
        when(agentExecutor.execute(5L, 10L, plan)).thenReturn(List.of(step));
        when(reporter.report("统计销售额", "汇总销售额", List.of(step))).thenReturn("销售额已汇总");

        Result result = service.createTask(10L, "统计销售额");

        assertTrue(result.getSuccess());
        assertEquals(5L, result.getData());
        assertEquals("DONE", storedTask.get().getStatus());
        assertEquals("销售额已汇总", storedTask.get().getFinalAnswer());
        assertNull(UserHolder.getUser());
    }
}
