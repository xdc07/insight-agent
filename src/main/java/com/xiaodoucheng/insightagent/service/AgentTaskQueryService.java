package com.xiaodoucheng.insightagent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.AgentTask;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.mapper.AgentTaskMapper;
import com.xiaodoucheng.insightagent.mapper.AgentTaskStepMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AgentTaskQueryService {

    private final AgentTaskMapper taskMapper;
    private final AgentTaskStepMapper stepMapper;

    public AgentTaskQueryService(AgentTaskMapper taskMapper, AgentTaskStepMapper stepMapper) {
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
    }

    public Result getTask(Long taskId) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        AgentTask task = taskMapper.selectById(taskId);
        if (task == null || !task.getUserId().equals(user.getId())) {
            return Result.fail("任务不存在");
        }
        List<AgentTaskStep> steps = stepMapper.selectList(
                new LambdaQueryWrapper<AgentTaskStep>()
                        .eq(AgentTaskStep::getTaskId, taskId)
                        .orderByAsc(AgentTaskStep::getStepNo));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("task", task);
        detail.put("steps", steps);
        return Result.ok(detail);
    }
}
