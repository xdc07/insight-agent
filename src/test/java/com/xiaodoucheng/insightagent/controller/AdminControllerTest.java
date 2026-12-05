package com.xiaodoucheng.insightagent.controller;

import com.xiaodoucheng.insightagent.common.RedisConstants;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.User;
import com.xiaodoucheng.insightagent.mapper.AuditLogMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetRowMapper;
import com.xiaodoucheng.insightagent.mapper.UserMapper;
import com.xiaodoucheng.insightagent.service.AuditLogService;
import com.xiaodoucheng.insightagent.utils.LoginInterceptor;
import com.xiaodoucheng.insightagent.utils.RefreshTokenInterceptor;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminControllerTest {

    @Mock
    private UserMapper userMapper;
    @Mock
    private DatasetMapper datasetMapper;
    @Mock
    private DatasetRowMapper datasetRowMapper;
    @Mock
    private AuditLogMapper auditLogMapper;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private HashOperations<String, Object, Object> hashOperations;
    @Mock
    private Cursor<String> cursor;

    private AdminController controller;

    @BeforeEach
    void setUp() {
        controller = new AdminController(userMapper, datasetMapper, datasetRowMapper,
                auditLogMapper, auditLogService, stringRedisTemplate);
        UserDTO admin = new UserDTO();
        admin.setId(1L);
        admin.setRole("ADMIN");
        UserHolder.saveUser(admin);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    @Test
    void updateRoleDeletesOnlyTargetUsersTokensAndOldTokenIsRejected() {
        User target = new User();
        target.setId(2L);
        target.setRole("ADMIN");
        when(userMapper.selectById(2L)).thenReturn(target);

        String oldToken = RedisConstants.LOGIN_USER_KEY + "old-token";
        String secondToken = RedisConstants.LOGIN_USER_KEY + "second-token";
        String otherToken = RedisConstants.LOGIN_USER_KEY + "other-user";
        Map<String, Map<Object, Object>> tokenStore = new HashMap<>();
        tokenStore.put(oldToken, new HashMap<>(Map.of("id", "2", "role", "ADMIN")));
        tokenStore.put(secondToken, new HashMap<>(Map.of("id", "2", "role", "ADMIN")));
        tokenStore.put(otherToken, new HashMap<>(Map.of("id", "3", "role", "USER")));

        when(stringRedisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(true, true, true, false);
        when(cursor.next()).thenReturn(oldToken, secondToken, otherToken);
        doReturn(hashOperations).when(stringRedisTemplate).opsForHash();
        when(hashOperations.get(any(String.class), any(String.class)))
                .thenAnswer(invocation -> tokenStore.get(invocation.getArgument(0)).get("id"));
        when(hashOperations.entries(any(String.class)))
                .thenAnswer(invocation -> tokenStore.getOrDefault(invocation.getArgument(0), Map.of()));
        doAnswer(invocation -> {
            Collection<String> keys = invocation.getArgument(0);
            keys.forEach(tokenStore::remove);
            return (long) keys.size();
        }).when(stringRedisTemplate).delete(any(Collection.class));

        assertTrue(controller.updateRole(2L, Map.of("role", "USER")).getSuccess());

        assertEquals("USER", target.getRole());
        verify(stringRedisTemplate).delete(Set.of(oldToken, secondToken));
        assertTrue(tokenStore.containsKey(otherToken));
        UserHolder.removeUser();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("authorization", "old-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(new RefreshTokenInterceptor(stringRedisTemplate).preHandle(request, response, new Object()));
        assertNull(UserHolder.getUser());
        assertFalse(new LoginInterceptor().preHandle(request, response, new Object()));
        assertEquals(401, response.getStatus());
    }

    @Test
    void updateRoleDoesNotChangeDatabaseRoleWhenTokenScanFails() {
        User target = new User();
        target.setId(2L);
        target.setRole("ADMIN");
        when(userMapper.selectById(2L)).thenReturn(target);
        when(stringRedisTemplate.scan(any(ScanOptions.class)))
                .thenThrow(new IllegalStateException("Redis unavailable"));

        assertThrows(IllegalStateException.class,
                () -> controller.updateRole(2L, Map.of("role", "USER")));

        assertEquals("ADMIN", target.getRole());
        verify(userMapper, never()).updateById(any(User.class));
        verifyNoInteractions(auditLogService);
    }
}
