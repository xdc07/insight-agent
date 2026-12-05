package com.xiaodoucheng.insightagent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaodoucheng.insightagent.common.RedisConstants;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.LoginFormDTO;
import com.xiaodoucheng.insightagent.entity.User;
import com.xiaodoucheng.insightagent.mapper.UserMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class UserService {

    private static final long SEND_CODE_INTERVAL_SECONDS = 60L;
    private static final int MAX_LOGIN_FAILURES = 5;
    private static final long LOGIN_FAILURE_WINDOW_MINUTES = 5L;
    private static final String SEND_CODE_LIMIT_KEY = "login:code:send:";
    private static final String LOGIN_FAILURE_KEY = "login:fail:";

    private final UserMapper userMapper;
    private final StringRedisTemplate stringRedisTemplate;

    public UserService(UserMapper userMapper, StringRedisTemplate stringRedisTemplate) {
        this.userMapper = userMapper;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public Result sendCode(String phone) {
        if (phone == null || !phone.matches("^1[3-9]\\d{9}$")) {
            return Result.fail("手机号格式错误");
        }
        Boolean allowed = stringRedisTemplate.opsForValue().setIfAbsent(
                SEND_CODE_LIMIT_KEY + phone, "1", SEND_CODE_INTERVAL_SECONDS, TimeUnit.SECONDS);
        if (!Boolean.TRUE.equals(allowed)) {
            return Result.fail("验证码发送太频繁，请稍后再试");
        }
        String code = String.valueOf(ThreadLocalRandom.current().nextInt(100000, 1000000));
        stringRedisTemplate.opsForValue().set(RedisConstants.LOGIN_CODE_KEY + phone, code,
                RedisConstants.LOGIN_CODE_TTL, TimeUnit.MINUTES);
        log.info("发送短信验证码成功，手机号：{}，验证码：{}", phone, code);
        return Result.ok();
    }

    public Result login(LoginFormDTO form) {
        String phone = form.getPhone();
        if (phone == null || !phone.matches("^1[3-9]\\d{9}$")) {
            return Result.fail("手机号格式错误");
        }
        String failureKey = LOGIN_FAILURE_KEY + phone;
        String failureCount = stringRedisTemplate.opsForValue().get(failureKey);
        if (failureCount != null && Long.parseLong(failureCount) >= MAX_LOGIN_FAILURES) {
            return Result.fail("登录失败次数过多，请稍后再试");
        }
        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY + phone);
        if (cacheCode == null || !cacheCode.equals(form.getCode())) {
            Long failures = stringRedisTemplate.opsForValue().increment(failureKey);
            if (failures != null && (failures == 1 || failures == MAX_LOGIN_FAILURES)) {
                stringRedisTemplate.expire(failureKey, LOGIN_FAILURE_WINDOW_MINUTES, TimeUnit.MINUTES);
            }
            if (failures != null && failures >= MAX_LOGIN_FAILURES) {
                return Result.fail("登录失败次数过多，请稍后再试");
            }
            return Result.fail("验证码错误");
        }
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getPhone, phone));
        if (user == null) {
            user = new User();
            user.setPhone(phone);
            user.setNickName("user_" + phone.substring(7));
            // 新用户默认是普通用户，管理员只能由已有的管理员在后台改，不能自己注册成管理员。
            user.setRole("USER");
            userMapper.insert(user);
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        Map<String, String> userMap = new HashMap<>();
        userMap.put("id", user.getId().toString());
        userMap.put("phone", user.getPhone());
        userMap.put("nickName", user.getNickName());
        if (user.getIcon() != null) {
            userMap.put("icon", user.getIcon());
        }
        // 角色跟着 Token 一起存进 Redis，后面 RefreshTokenInterceptor 会把它恢复到 ThreadLocal 里。
        // 老用户在加 role 字段之前注册的，库里可能是空，空就按 USER 算。
        String role = user.getRole();
        if (role == null || role.isBlank()) {
            role = "USER";
        }
        userMap.put("role", role);
        String tokenKey = RedisConstants.LOGIN_USER_KEY + token;
        stringRedisTemplate.opsForHash().putAll(tokenKey, userMap);
        stringRedisTemplate.expire(tokenKey, RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);
        stringRedisTemplate.delete(RedisConstants.LOGIN_CODE_KEY + phone);
        stringRedisTemplate.delete(failureKey);
        return Result.ok(token);
    }
    public Result updateProfile(String nickName, String icon, String token) {
        User user = userMapper.selectById(UserHolder.getUser().getId());
        if (user == null) {
            return Result.fail("用户不存在");
        }
        String tokenKey = RedisConstants.LOGIN_USER_KEY + token;
        if (nickName != null && !nickName.isBlank()) {
            user.setNickName(nickName.trim());
            stringRedisTemplate.opsForHash().put(tokenKey, "nickName", user.getNickName());
        }
        if (icon != null) {
            user.setIcon(icon);
            stringRedisTemplate.opsForHash().put(tokenKey, "icon", icon);
        }
        userMapper.updateById(user);
        return Result.ok();
    }

}
