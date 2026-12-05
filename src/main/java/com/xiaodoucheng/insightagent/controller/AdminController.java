package com.xiaodoucheng.insightagent.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaodoucheng.insightagent.common.RedisConstants;
import com.xiaodoucheng.insightagent.common.RequireRole;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.entity.AuditLog;
import com.xiaodoucheng.insightagent.entity.Dataset;
import com.xiaodoucheng.insightagent.entity.DatasetRow;
import com.xiaodoucheng.insightagent.entity.User;
import com.xiaodoucheng.insightagent.mapper.AuditLogMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetRowMapper;
import com.xiaodoucheng.insightagent.mapper.UserMapper;
import com.xiaodoucheng.insightagent.service.AuditLogService;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 管理员接口，整个类都要求 ADMIN 角色。
 * 普通用户调这里会先被 LoginInterceptor 拦（没登录是 401），
 * 登录了但不是管理员会被 RoleInterceptor 拦（403）。
 * 修改角色后清理该用户已有的 Token，用户需要重新登录。
 * 删数据集、改角色这类敏感操作会写审计日志，可以用 /admin/audit-logs 回看。
 */
@RestController
@RequestMapping("/admin")
@RequireRole("ADMIN")
public class AdminController {

    private final UserMapper userMapper;
    private final DatasetMapper datasetMapper;
    private final DatasetRowMapper datasetRowMapper;
    private final AuditLogMapper auditLogMapper;
    private final AuditLogService auditLogService;
    private final StringRedisTemplate stringRedisTemplate;

    public AdminController(UserMapper userMapper, DatasetMapper datasetMapper,
                           DatasetRowMapper datasetRowMapper, AuditLogMapper auditLogMapper,
                           AuditLogService auditLogService, StringRedisTemplate stringRedisTemplate) {
        this.userMapper = userMapper;
        this.datasetMapper = datasetMapper;
        this.datasetRowMapper = datasetRowMapper;
        this.auditLogMapper = auditLogMapper;
        this.auditLogService = auditLogService;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @GetMapping("/users")
    public Result users() {
        // LambdaQueryWrapper 只能用方法引用排序，不能传字符串 "id"，字符串版是 QueryWrapper 才有的。
        return Result.ok(userMapper.selectList(
                new LambdaQueryWrapper<User>().orderByDesc(User::getId)));
    }

    @GetMapping("/datasets")
    public Result datasets() {
        return Result.ok(datasetMapper.selectList(
                new LambdaQueryWrapper<Dataset>().orderByDesc(Dataset::getId)));
    }

    @DeleteMapping("/datasets/{id}")
    public Result deleteDataset(@PathVariable Long id) {
        Dataset dataset = datasetMapper.selectById(id);
        if (dataset == null) {
            return Result.fail("数据集不存在");
        }
        if ("PROCESSING".equals(dataset.getStatus())) {
            return Result.fail("数据还在处理中，稍后再删");
        }
        datasetRowMapper.delete(new LambdaQueryWrapper<DatasetRow>()
                .eq(DatasetRow::getDatasetId, id));
        datasetMapper.deleteById(id);
        stringRedisTemplate.delete("insight:dataset:overview:" + id);
        // 顺手把这个数据集的对话记忆也清掉，普通删除那条路现在还没清，这里管理员删就一起清了。
        Set<String> memoryKeys = stringRedisTemplate.keys("insight:chat:memory:*:" + id);
        if (memoryKeys != null && !memoryKeys.isEmpty()) {
            stringRedisTemplate.delete(memoryKeys);
        }
        auditLogService.log("DELETE_DATASET", "DATASET", id,
                "删除数据集《" + dataset.getName() + "》（原属用户 " + dataset.getUserId() + "）");
        return Result.ok();
    }

    @PutMapping("/users/{id}/role")
    public Result updateRole(@PathVariable Long id, @RequestBody Map<String, String> body) {
        String role = body.get("role");
        if (role == null || (!"USER".equals(role) && !"ADMIN".equals(role))) {
            return Result.fail("角色只能是 USER 或 ADMIN");
        }
        User user = userMapper.selectById(id);
        if (user == null) {
            return Result.fail("用户不存在");
        }
        if (UserHolder.getUser().getId().equals(id) && "USER".equals(role)) {
            return Result.fail("不能把自己的管理员身份去掉");
        }
        String oldRole = user.getRole();
        if (!role.equals(oldRole)) {
            Set<String> tokensToDelete = new HashSet<>();
            ScanOptions scanOptions = ScanOptions.scanOptions()
                    .match(RedisConstants.LOGIN_USER_KEY + "*").count(1000).build();
            try (Cursor<String> tokens = stringRedisTemplate.scan(scanOptions)) {
                while (tokens.hasNext()) {
                    String tokenKey = tokens.next();
                    Object tokenUserId = stringRedisTemplate.opsForHash().get(tokenKey, "id");
                    if (id.toString().equals(tokenUserId)) {
                        tokensToDelete.add(tokenKey);
                    }
                }
            }
            if (!tokensToDelete.isEmpty()) {
                stringRedisTemplate.delete(tokensToDelete);
            }
        }
        user.setRole(role);
        userMapper.updateById(user);
        auditLogService.log("UPDATE_ROLE", "USER", id,
                "用户角色从 " + oldRole + " 改为 " + role);
        return Result.ok();
    }

    /** 看最近 100 条审计日志，管理员专用。 */
    @GetMapping("/audit-logs")
    public Result auditLogs() {
        return Result.ok(auditLogMapper.selectList(
                new LambdaQueryWrapper<AuditLog>()
                        .orderByDesc(AuditLog::getId)
                        .last("LIMIT 100")));
    }
}
