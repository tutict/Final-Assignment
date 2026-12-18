package com.tutict.finalassignmentbackend.reliability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.mapper.offense.OffenseRecordMapper;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.repository.OffenseInformationSearchRepository;
import com.tutict.finalassignmentbackend.security.crypto.SensitiveDataPersistenceService;
import com.tutict.finalassignmentbackend.service.admin.SysUserService;
import com.tutict.finalassignmentbackend.service.offense.OffenseRecordService;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class TerminalFailureMarkerTest {

    @Test
    void sysUserFailureMarkerNeverOverwritesSuccessRow() {
        SysRequestHistoryMapper historyMapper = mock(SysRequestHistoryMapper.class);
        SysRequestHistory success = successHistory(11L);
        when(historyMapper.selectByIdempotencyKey("user-key")).thenReturn(success);
        SysUserService service = new SysUserService(
                mock(com.tutict.finalassignmentbackend.mapper.admin.SysUserMapper.class),
                historyMapper,
                mock(com.tutict.finalassignmentbackend.repository.SysUserSearchRepository.class),
                mock(PasswordEncoder.class),
                mock(SensitiveDataPersistenceService.class));

        service.markHistoryFailure("user-key", "boom");

        verify(historyMapper, never()).updateById(any(SysRequestHistory.class));
        verify(historyMapper).markFailedIfNotSuccess(eq(11L), eq("boom"), any(LocalDateTime.class));
        assertThat(success.getBusinessStatus()).isEqualTo("SUCCESS");
    }

    @Test
    void offenseFailureMarkerNeverOverwritesSuccessRow() {
        SysRequestHistoryMapper historyMapper = mock(SysRequestHistoryMapper.class);
        SysRequestHistory success = successHistory(12L);
        when(historyMapper.selectByIdempotencyKey("offense-key")).thenReturn(success);
        OffenseRecordService service = new OffenseRecordService(
                mock(OffenseRecordMapper.class),
                historyMapper,
                mock(OffenseInformationSearchRepository.class),
                null,
                new ObjectMapper());

        service.markHistoryFailure("offense-key", "boom");

        verify(historyMapper, never()).updateById(any(SysRequestHistory.class));
        verify(historyMapper).markFailedIfNotSuccess(eq(12L), eq("boom"), any(LocalDateTime.class));
        assertThat(success.getBusinessStatus()).isEqualTo("SUCCESS");
    }

    private static SysRequestHistory successHistory(Long id) {
        SysRequestHistory history = new SysRequestHistory();
        history.setId(id);
        history.setBusinessStatus("SUCCESS");
        history.setRequestParams("DONE");
        return history;
    }
}
