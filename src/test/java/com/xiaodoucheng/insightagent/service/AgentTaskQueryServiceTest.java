package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.AgentTask;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.mapper.AgentTaskMapper;
import com.xiaodoucheng.insightagent.mapper.AgentTaskStepMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentTaskQueryServiceTest {

    @Mock
    private AgentTaskMapper taskMapper;
    @Mock
    private AgentTaskStepMapper stepMapper;

    private AgentTaskQueryService service;

    @BeforeEach
    void setUp() {
        service = new AgentTaskQueryService(taskMapper, stepMapper);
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

    @Test
    void getTaskRejectsUnauthenticatedRequest() {
        Result result = service.getTask(10L);

        assertFalse(result.getSuccess());
        assertEquals("未登录", result.getErrorMsg());
        verifyNoInteractions(taskMapper, stepMapper);
    }

    @Test
    void getTaskRejectsMissingTask() {
        login();

        Result result = service.getTask(10L);

        assertFalse(result.getSuccess());
        assertEquals("任务不存在", result.getErrorMsg());
        verifyNoInteractions(stepMapper);
    }

    @Test
    void getTaskRejectsOtherUsersTaskBeforeReadingSteps() {
        login();
        AgentTask task = new AgentTask();
        task.setUserId(2L);
        when(taskMapper.selectById(10L)).thenReturn(task);

        Result result = service.getTask(10L);

        assertFalse(result.getSuccess());
        assertEquals("任务不存在", result.getErrorMsg());
        verifyNoInteractions(stepMapper);
    }

    @Test
    void getTaskReturnsOwnedTaskAndSteps() {
        login();
        AgentTask task = new AgentTask();
        task.setId(10L);
        task.setUserId(1L);
        AgentTaskStep step = new AgentTaskStep();
        step.setTaskId(10L);
        step.setStepNo(1);
        List<AgentTaskStep> steps = List.of(step);
        when(taskMapper.selectById(10L)).thenReturn(task);
        when(stepMapper.selectList(any())).thenReturn(steps);

        Result result = service.getTask(10L);

        assertTrue(result.getSuccess());
        Map<?, ?> detail = (Map<?, ?>) result.getData();
        assertSame(task, detail.get("task"));
        assertSame(steps, detail.get("steps"));
    }
}
