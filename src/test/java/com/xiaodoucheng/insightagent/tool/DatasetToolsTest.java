package com.xiaodoucheng.insightagent.tool;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.service.DatasetService;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ToolContext;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DatasetToolsTest {

    @Mock
    private DatasetService datasetService;

    private DatasetTools tools;

    @BeforeEach
    void setUp() {
        tools = new DatasetTools(datasetService);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private ToolContext context() {
        return new ToolContext(Map.of("userId", 7L));
    }

    @Test
    void overviewRejectsMissingIdentityWithoutCallingService() {
        String answer = tools.getDatasetOverview(10L, new ToolContext(Map.of()));

        assertEquals("用户身份缺失，请重新登录后再试", answer);
        verifyNoInteractions(datasetService);
    }

    @Test
    void overviewUsesContextIdentityAndClearsItAfterSuccess() {
        when(datasetService.overview(10L)).thenAnswer(invocation -> {
            assertEquals(7L, UserHolder.getUser().getId());
            return Result.ok(Map.of("rowCount", 3));
        });

        String answer = tools.getDatasetOverview(10L, context());

        assertEquals("{\"rowCount\":3}", answer);
        assertNull(UserHolder.getUser());
    }

    @Test
    void groupStatsReturnsServiceFailureAndClearsIdentity() {
        when(datasetService.groupBy(10L, "门店", "销售额", "SUM"))
                .thenReturn(Result.fail("数据集不存在"));

        String answer = tools.groupStats(10L, "门店", "销售额", "SUM", context());

        assertEquals("分组统计失败，请检查列名是否正确", answer);
        assertNull(UserHolder.getUser());
    }

    @Test
    void trendAnalysisSerializesResult() {
        when(datasetService.trend(10L, "日期", "销售额", "SUM"))
                .thenReturn(Result.ok(Map.of("series", List.of())));

        String answer = tools.trendAnalysis(10L, "日期", "销售额", "SUM", context());

        assertEquals("{\"series\":[]}", answer);
        verify(datasetService).trend(10L, "日期", "销售额", "SUM");
        assertNull(UserHolder.getUser());
    }

    @Test
    void chartDataReturnsServiceFailure() {
        when(datasetService.chartData(10L, "pie", "门店", "销售额", "SUM"))
                .thenReturn(Result.fail("数值列不存在"));

        String answer = tools.chartData(10L, "pie", "门店", "销售额", "SUM", context());

        assertEquals("生成图表数据失败，请检查列名是否正确", answer);
        assertNull(UserHolder.getUser());
    }
}
