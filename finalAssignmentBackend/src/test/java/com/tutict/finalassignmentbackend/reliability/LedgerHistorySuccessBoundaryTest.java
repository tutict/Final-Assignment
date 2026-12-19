package com.tutict.finalassignmentbackend.reliability;

import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LedgerHistorySuccessBoundaryTest {
    @Test
    void missingReservationCannotBeReportedAsSuccessful() {
        SysRequestHistoryMapper mapper = mock(SysRequestHistoryMapper.class);
        assertThatThrownBy(() -> new LedgerHistoryReserve(mapper, mock(ReliabilityMetrics.class)).markSuccess("key", 1L))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void zeroAffectedRowsCannotBeReportedAsSuccessful() {
        SysRequestHistoryMapper mapper = mock(SysRequestHistoryMapper.class);
        when(mapper.selectByIdempotencyKey("key")).thenReturn(new SysRequestHistory());
        when(mapper.updateById(any(SysRequestHistory.class))).thenReturn(0);
        assertThatThrownBy(() -> new LedgerHistoryReserve(mapper, mock(ReliabilityMetrics.class)).markSuccess("key", 1L))
                .isInstanceOf(IllegalStateException.class);
    }
}
