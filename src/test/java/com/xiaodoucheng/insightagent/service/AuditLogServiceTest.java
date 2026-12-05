package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.AuditLog;
import com.xiaodoucheng.insightagent.mapper.AuditLogMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuditLogServiceTest {

    @Mock
    private AuditLogMapper auditLogMapper;

    private AuditLogService service;

    @BeforeEach
    void setUp() {
        service = new AuditLogService(auditLogMapper);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    @Test
    void logRecordsCurrentUserAndTarget() {
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);

        service.log("DELETE_DATASET", "dataset", 10L, "removed");

        verify(auditLogMapper).insert(org.mockito.ArgumentMatchers.<AuditLog>argThat(record -> record.getUserId().equals(7L)
                && record.getTargetId().equals(10L)
                && "DELETE_DATASET".equals(record.getAction())
                && "removed".equals(record.getDetail())));
    }

    @Test
    void logUsesAnonymousUserIdWhenContextIsMissing() {
        service.log("DELETE_DATASET", "dataset", 10L, "removed");

        verify(auditLogMapper).insert(org.mockito.ArgumentMatchers.<AuditLog>argThat(record -> record.getUserId().equals(0L)));
    }

    @Test
    void logDoesNotPropagateDatabaseFailure() {
        doThrow(new IllegalStateException("database unavailable"))
                .when(auditLogMapper).insert(any(AuditLog.class));

        assertDoesNotThrow(() -> service.log("DELETE_DATASET", "dataset", 10L, "removed"));
    }
}
