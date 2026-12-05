package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.PlanDTO;
import com.xiaodoucheng.insightagent.dto.PlanStepDTO;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.mapper.AgentTaskStepMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentExecutorTest {

    @Mock
    private DatasetService datasetService;
    @Mock
    private AgentTaskStepMapper stepMapper;

    private AgentExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new AgentExecutor(datasetService, stepMapper);
    }

    private PlanDTO plan(String toolName, Map<String, Object> arguments) {
        PlanStepDTO step = new PlanStepDTO();
        step.setStepNo(1);
        step.setDescription("计算统计结果");
        step.setToolName(toolName);
        step.setArguments(arguments);
        PlanDTO plan = new PlanDTO();
        plan.setGoal("回答问题");
        plan.setSteps(List.of(step));
        return plan;
    }

    @Test
    void executeStoresSuccessfulOverviewStep() {
        when(datasetService.overview(10L)).thenReturn(Result.ok(Map.of("rowCount", 3)));

        List<AgentTaskStep> steps = executor.execute(5L, 10L,
                plan("getDatasetOverview", Map.of()));

        assertEquals(1, steps.size());
        AgentTaskStep step = steps.get(0);
        assertEquals("SUCCESS", step.getStatus());
        assertEquals(0, step.getRetryCount());
        assertEquals("{\"rowCount\":3}", step.getResultJson());
        assertNotNull(step.getDurationMs());
        assertNotNull(step.getFinishTime());
        verify(stepMapper).insert(step);
        verify(stepMapper, times(2)).updateById(step);
    }

    @Test
    void executeMarksBusinessFailureWithoutRetry() {
        when(datasetService.groupBy(10L, "门店", "销售额", "SUM"))
                .thenReturn(Result.fail("列不存在"));

        AgentTaskStep step = executor.execute(5L, 10L,
                plan("groupStats", Map.of("groupColumn", "门店", "valueColumn", "销售额",
                        "agg", "SUM"))).get(0);

        assertEquals("FAILED", step.getStatus());
        assertEquals("列不存在", step.getErrorMessage());
        assertEquals(0, step.getRetryCount());
        verify(datasetService).groupBy(10L, "门店", "销售额", "SUM");
    }

    @Test
    void executeRetriesThrownExceptionOnce() {
        when(datasetService.overview(10L))
                .thenThrow(new IllegalStateException("temporary failure"))
                .thenReturn(Result.ok(Map.of("rowCount", 3)));

        AgentTaskStep step = executor.execute(5L, 10L,
                plan("getDatasetOverview", Map.of())).get(0);

        assertEquals("SUCCESS", step.getStatus());
        assertEquals(1, step.getRetryCount());
        verify(datasetService, times(2)).overview(10L);
    }

    @Test
    void executeRejectsUnknownToolWithoutCallingDatasetService() {
        AgentTaskStep step = executor.execute(5L, 10L,
                plan("unknownTool", Map.of())).get(0);

        assertEquals("FAILED", step.getStatus());
        assertTrue(step.getErrorMessage().contains("工具名不合法"));
        org.mockito.Mockito.verifyNoInteractions(datasetService);
    }
}
