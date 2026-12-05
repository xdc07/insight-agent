package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.Dataset;
import com.xiaodoucheng.insightagent.mapper.DatasetMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetRowMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DatasetServiceAccessTest {

    @Mock
    private DatasetMapper datasetMapper;
    @Mock
    private DatasetRowMapper datasetRowMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private DatasetParseService datasetParseService;

    private DatasetService datasetService;

    @BeforeEach
    void setUp() {
        datasetService = new DatasetService(datasetMapper, datasetRowMapper,
                stringRedisTemplate, datasetParseService);
        UserDTO user = new UserDTO();
        user.setId(1L);
        UserHolder.saveUser(user);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private Dataset dataset(long ownerId, String status) {
        Dataset dataset = new Dataset();
        dataset.setId(10L);
        dataset.setUserId(ownerId);
        dataset.setStatus(status);
        dataset.setColumnsJson("[\"门店\",\"销售额\"]");
        return dataset;
    }

    @Test
    void uploadRejectsEmptyAndUnsupportedFiles() {
        assertFalse(datasetService.upload(null).getSuccess());

        MultipartFile emptyFile = mock(MultipartFile.class);
        when(emptyFile.isEmpty()).thenReturn(true);
        assertEquals("文件不能为空", datasetService.upload(emptyFile).getErrorMsg());

        MultipartFile unsupportedFile = mock(MultipartFile.class);
        when(unsupportedFile.isEmpty()).thenReturn(false);
        when(unsupportedFile.getOriginalFilename()).thenReturn("report.pdf");
        assertEquals("只支持 xlsx、xls、csv 文件", datasetService.upload(unsupportedFile).getErrorMsg());
        verifyNoInteractions(datasetMapper, datasetParseService);
    }

    @Test
    void uploadMarksDatasetFailedWhenParsingJobIsRejected() {
        MockMultipartFile file = new MockMultipartFile("file", "data.csv", "text/csv", new byte[]{1});
        doAnswer(invocation -> {
            Dataset dataset = invocation.getArgument(0);
            dataset.setId(10L);
            return 1;
        }).when(datasetMapper).insert(any(Dataset.class));
        doThrow(new RejectedExecutionException("queue full"))
                .when(datasetParseService).parseAsync(eq(10L), any(byte[].class), eq("csv"));

        Result result = datasetService.upload(file);

        assertFalse(result.getSuccess());
        assertEquals("系统正忙，请稍后再上传", result.getErrorMsg());
        verify(datasetMapper).updateById(org.mockito.ArgumentMatchers.<Dataset>argThat(dataset ->
                dataset.getId().equals(10L) && "FAILED".equals(dataset.getStatus())));
    }

    @Test
    void uploadQueuesValidFileAndReturnsDatasetId() {
        MockMultipartFile file = new MockMultipartFile("file", "data.csv", "text/csv", new byte[]{1});
        doAnswer(invocation -> {
            Dataset dataset = invocation.getArgument(0);
            dataset.setId(10L);
            return 1;
        }).when(datasetMapper).insert(any(Dataset.class));

        Result result = datasetService.upload(file);

        assertTrue(result.getSuccess());
        assertEquals(10L, result.getData());
        verify(datasetMapper).insert(org.mockito.ArgumentMatchers.<Dataset>argThat(dataset ->
                dataset.getUserId().equals(1L) && "PROCESSING".equals(dataset.getStatus())));
        verify(datasetParseService).parseAsync(eq(10L), any(byte[].class), eq("csv"));
    }

    @Test
    void detailRejectsMissingAndForeignDatasetsBeforeReadingRows() {
        assertEquals("数据集不存在", datasetService.detail(10L).getErrorMsg());
        when(datasetMapper.selectById(10L)).thenReturn(dataset(2L, "DONE"));
        assertEquals("数据集不存在", datasetService.detail(10L).getErrorMsg());
        verifyNoInteractions(datasetRowMapper);
    }

    @Test
    void overviewChecksOwnershipBeforeReadingSharedCache() {
        when(datasetMapper.selectById(10L)).thenReturn(dataset(2L, "DONE"));

        Result result = datasetService.overview(10L);

        assertFalse(result.getSuccess());
        assertEquals("数据集不存在", result.getErrorMsg());
        verifyNoInteractions(stringRedisTemplate, datasetRowMapper);
    }

    @Test
    void overviewReturnsCachedDataForOwner() {
        when(datasetMapper.selectById(10L)).thenReturn(dataset(1L, "DONE"));
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("insight:dataset:overview:10"))
                .thenReturn("{\"rowCount\":3,\"colCount\":2}");

        Result result = datasetService.overview(10L);

        assertTrue(result.getSuccess());
        assertEquals(3, ((Map<?, ?>) result.getData()).get("rowCount"));
        verifyNoInteractions(datasetRowMapper);
    }

    @Test
    void overviewRejectsDatasetStillProcessing() {
        when(datasetMapper.selectById(10L)).thenReturn(dataset(1L, "PROCESSING"));

        Result result = datasetService.overview(10L);

        assertFalse(result.getSuccess());
        assertEquals("数据还在处理中，请稍等", result.getErrorMsg());
        verifyNoInteractions(stringRedisTemplate, datasetRowMapper);
    }

    @Test
    void groupByRejectsUnknownColumn() {
        when(datasetMapper.selectById(10L)).thenReturn(dataset(1L, "DONE"));
        when(datasetRowMapper.selectList(any())).thenReturn(List.of());

        Result result = datasetService.groupBy(10L, "不存在的列", "销售额", "SUM");

        assertFalse(result.getSuccess());
        assertEquals("分组列不存在：不存在的列", result.getErrorMsg());
    }

    @Test
    void groupByTrendAndChartRejectProcessingDataset() {
        when(datasetMapper.selectById(10L)).thenReturn(dataset(1L, "PROCESSING"));

        assertEquals("数据还在处理中，请稍等",
                datasetService.groupBy(10L, "门店", "销售额", "SUM").getErrorMsg());
        assertEquals("数据还在处理中，请稍等",
                datasetService.trend(10L, "门店", "销售额", "SUM").getErrorMsg());
        assertEquals("数据还在处理中，请稍等",
                datasetService.chartData(10L, "bar", "门店", "销售额", "SUM").getErrorMsg());
        verifyNoInteractions(datasetRowMapper);
    }

    @Test
    void groupByRejectsFailedAndUnknownStatuses() {
        when(datasetMapper.selectById(10L)).thenReturn(
                dataset(1L, "FAILED"), dataset(1L, "QUEUED"));

        assertEquals("数据解析失败，请重新上传",
                datasetService.groupBy(10L, "门店", "销售额", "SUM").getErrorMsg());
        assertEquals("数据解析失败，请重新上传",
                datasetService.groupBy(10L, "门店", "销售额", "SUM").getErrorMsg());
        verifyNoInteractions(datasetRowMapper);
    }

    @Test
    void deleteRejectsForeignDatasetWithoutSideEffects() {
        when(datasetMapper.selectById(10L)).thenReturn(dataset(2L, "DONE"));

        Result result = datasetService.delete(10L);

        assertFalse(result.getSuccess());
        verifyNoInteractions(datasetRowMapper, stringRedisTemplate);
    }

    @Test
    void deleteRemovesRowsDatasetAndCache() {
        Dataset dataset = dataset(1L, "DONE");
        when(datasetMapper.selectById(10L)).thenReturn(dataset);

        Result result = datasetService.delete(10L);

        assertTrue(result.getSuccess());
        verify(datasetRowMapper).delete(any());
        verify(datasetMapper).deleteById(10L);
        verify(stringRedisTemplate).delete("insight:dataset:overview:10");
    }
}
