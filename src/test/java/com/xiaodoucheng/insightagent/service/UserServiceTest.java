package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.common.RedisConstants;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.LoginFormDTO;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.User;
import com.xiaodoucheng.insightagent.mapper.UserMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserMapper userMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private HashOperations<String, Object, Object> hashOperations;

    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(userMapper, stringRedisTemplate);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private LoginFormDTO form(String phone, String code) {
        LoginFormDTO form = new LoginFormDTO();
        form.setPhone(phone);
        form.setCode(code);
        return form;
    }

    @Test
    void sendCodeRejectsMissingAndInvalidPhone() {
        assertEquals("手机号格式错误", userService.sendCode(null).getErrorMsg());
        assertEquals("手机号格式错误", userService.sendCode("123").getErrorMsg());
        verifyNoInteractions(stringRedisTemplate, userMapper);
    }

    @Test
    void sendCodeStoresSixDigitCodeWithExpiry() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent("login:code:send:13800138000", "1", 60L,
                TimeUnit.SECONDS)).thenReturn(true);

        Result result = userService.sendCode("13800138000");

        assertTrue(result.getSuccess());
        verify(valueOperations).set(eq(RedisConstants.LOGIN_CODE_KEY + "13800138000"),
                argThat(code -> code.matches("\\d{6}")),
                eq(RedisConstants.LOGIN_CODE_TTL), eq(TimeUnit.MINUTES));
    }

    @Test
    void sendCodeRejectsSecondRequestWithinSixtySeconds() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent("login:code:send:13800138000", "1", 60L,
                TimeUnit.SECONDS)).thenReturn(true, false);

        assertTrue(userService.sendCode("13800138000").getSuccess());
        Result second = userService.sendCode("13800138000");

        assertFalse(second.getSuccess());
        assertEquals("验证码发送太频繁，请稍后再试", second.getErrorMsg());
        verify(valueOperations, times(1)).set(eq(RedisConstants.LOGIN_CODE_KEY + "13800138000"),
                anyString(), eq(RedisConstants.LOGIN_CODE_TTL), eq(TimeUnit.MINUTES));
    }

    @Test
    void loginRejectsInvalidPhoneAndWrongCode() {
        assertEquals("手机号格式错误", userService.login(form("123", "123456")).getErrorMsg());
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenAnswer(invocation ->
                (RedisConstants.LOGIN_CODE_KEY + "13800138000").equals(invocation.getArgument(0))
                        ? "654321" : null);

        Result result = userService.login(form("13800138000", "123456"));

        assertFalse(result.getSuccess());
        assertEquals("验证码错误", result.getErrorMsg());
        verifyNoInteractions(userMapper);
    }

    @Test
    void loginCreatesOrdinaryUserAndStoresToken() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenAnswer(invocation ->
                (RedisConstants.LOGIN_CODE_KEY + "13800138000").equals(invocation.getArgument(0))
                        ? "123456" : null);
        doAnswer(invocation -> {
            User inserted = invocation.getArgument(0);
            inserted.setId(9L);
            return 1;
        }).when(userMapper).insert(any(User.class));
        doReturn(hashOperations).when(stringRedisTemplate).opsForHash();

        Result result = userService.login(form("13800138000", "123456"));

        assertTrue(result.getSuccess());
        String token = (String) result.getData();
        assertTrue(token.matches("[0-9a-f]{32}"));
        verify(userMapper).insert(org.mockito.ArgumentMatchers.<User>argThat(user -> "USER".equals(user.getRole())
                && "13800138000".equals(user.getPhone())));
        verify(hashOperations).putAll(eq(RedisConstants.LOGIN_USER_KEY + token),
                argThat(user -> "9".equals(user.get("id"))
                        && "USER".equals(user.get("role"))));
        verify(stringRedisTemplate).expire(RedisConstants.LOGIN_USER_KEY + token,
                RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);
        verify(stringRedisTemplate).delete(RedisConstants.LOGIN_CODE_KEY + "13800138000");
        verify(stringRedisTemplate).delete("login:fail:13800138000");
    }

    @Test
    void loginConsumesCodeSoItCannotBeReused() {
        String codeKey = RedisConstants.LOGIN_CODE_KEY + "13800138000";
        String failureKey = "login:fail:13800138000";
        Map<String, String> values = new HashMap<>();
        values.put(codeKey, "123456");
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenAnswer(invocation -> values.get(invocation.getArgument(0)));
        when(valueOperations.increment(failureKey)).thenReturn(1L);
        doAnswer(invocation -> values.remove(invocation.getArgument(0)) != null)
                .when(stringRedisTemplate).delete(anyString());
        User user = new User();
        user.setId(9L);
        user.setPhone("13800138000");
        user.setNickName("tester");
        user.setRole("USER");
        when(userMapper.selectOne(any())).thenReturn(user);
        doReturn(hashOperations).when(stringRedisTemplate).opsForHash();

        assertTrue(userService.login(form("13800138000", "123456")).getSuccess());
        Result reused = userService.login(form("13800138000", "123456"));

        assertFalse(reused.getSuccess());
        assertEquals("验证码错误", reused.getErrorMsg());
        verify(hashOperations, times(1)).putAll(anyString(), any(Map.class));
    }

    @Test
    void loginLocksPhoneAfterFiveWrongCodes() {
        String codeKey = RedisConstants.LOGIN_CODE_KEY + "13800138000";
        String failureKey = "login:fail:13800138000";
        Map<String, String> values = new HashMap<>();
        values.put(codeKey, "123456");
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenAnswer(invocation -> values.get(invocation.getArgument(0)));
        when(valueOperations.increment(failureKey)).thenAnswer(invocation -> {
            long failures = Long.parseLong(values.getOrDefault(failureKey, "0")) + 1;
            values.put(failureKey, String.valueOf(failures));
            return failures;
        });

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertEquals("验证码错误",
                    userService.login(form("13800138000", "000000")).getErrorMsg());
        }
        assertEquals("登录失败次数过多，请稍后再试",
                userService.login(form("13800138000", "000000")).getErrorMsg());
        assertEquals("登录失败次数过多，请稍后再试",
                userService.login(form("13800138000", "123456")).getErrorMsg());
        verify(valueOperations, times(5)).increment(failureKey);
        verify(stringRedisTemplate, times(2)).expire(failureKey, 5L, TimeUnit.MINUTES);
        verifyNoInteractions(userMapper);
    }

    @Test
    void loginDefaultsExistingUserWithoutRoleToOrdinaryUser() {
        User user = new User();
        user.setId(9L);
        user.setPhone("13800138000");
        user.setNickName("tester");
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenAnswer(invocation ->
                (RedisConstants.LOGIN_CODE_KEY + "13800138000").equals(invocation.getArgument(0))
                        ? "123456" : null);
        when(userMapper.selectOne(any())).thenReturn(user);
        doReturn(hashOperations).when(stringRedisTemplate).opsForHash();

        Result result = userService.login(form("13800138000", "123456"));

        assertTrue(result.getSuccess());
        verify(userMapper, never()).insert(any(User.class));
        verify(hashOperations).putAll(anyString(),
                argThat(values -> "USER".equals(values.get("role"))));
    }

    @Test
    void updateProfileRejectsMissingUser() {
        UserDTO current = new UserDTO();
        current.setId(9L);
        UserHolder.saveUser(current);

        Result result = userService.updateProfile("new name", "icon.png", "token");

        assertFalse(result.getSuccess());
        assertEquals("用户不存在", result.getErrorMsg());
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void updateProfilePersistsTrimmedNameAndIconToDatabaseAndToken() {
        UserDTO current = new UserDTO();
        current.setId(9L);
        UserHolder.saveUser(current);
        User user = new User();
        user.setId(9L);
        when(userMapper.selectById(9L)).thenReturn(user);
        doReturn(hashOperations).when(stringRedisTemplate).opsForHash();

        Result result = userService.updateProfile("  Alice  ", "avatar.png", "token");

        assertTrue(result.getSuccess());
        assertEquals("Alice", user.getNickName());
        assertEquals("avatar.png", user.getIcon());
        verify(hashOperations).put(RedisConstants.LOGIN_USER_KEY + "token", "nickName", "Alice");
        verify(hashOperations).put(RedisConstants.LOGIN_USER_KEY + "token", "icon", "avatar.png");
        verify(userMapper).updateById(user);
    }
}
