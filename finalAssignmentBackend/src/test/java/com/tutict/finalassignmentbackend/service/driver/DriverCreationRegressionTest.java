package com.tutict.finalassignmentbackend.service.driver;

import com.tutict.finalassignmentbackend.entity.driver.DriverInformation;
import com.tutict.finalassignmentbackend.entity.elastic.DriverInformationDocument;
import com.tutict.finalassignmentbackend.mapper.admin.SysUserMapper;
import com.tutict.finalassignmentbackend.mapper.driver.DriverInformationMapper;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.repository.DriverInformationSearchRepository;
import com.tutict.finalassignmentbackend.security.crypto.SensitiveDataPersistenceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DriverCreationRegressionTest {
    private final DriverInformationMapper mapper = mock(DriverInformationMapper.class);
    private final DriverInformationSearchRepository index = mock(DriverInformationSearchRepository.class);
    private final SensitiveDataPersistenceService crypto = mock(SensitiveDataPersistenceService.class);
    private final DriverInformationService service = new DriverInformationService(mapper,
            mock(SysUserMapper.class), mock(SysRequestHistoryMapper.class), index, crypto);

    @Test
    void creationReturnsDatabaseDefaultsAndIndexesThemOnlyAfterCommit() {
        DriverInformation request = new DriverInformation();
        request.setName("Default Driver");
        DriverInformation stored = new DriverInformation();
        stored.setDriverId(9L);
        stored.setName("Default Driver");
        stored.setCurrentPoints(12);
        stored.setStatus("Active");
        stored.setGender("Other");
        when(mapper.insert(any(DriverInformation.class))).thenAnswer(invocation -> {
            request.setDriverId(9L);
            return 1;
        });
        when(mapper.selectById(9L)).thenReturn(stored);
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(service.createDriver(request)).isSameAs(stored);
            verifyNoInteractions(index);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            ArgumentCaptor<DriverInformationDocument> document = ArgumentCaptor.forClass(DriverInformationDocument.class);
            verify(index).save(document.capture());
            assertThat(document.getValue().toEntity().getCurrentPoints()).isEqualTo(12);
            assertThat(document.getValue().toEntity().getStatus()).isEqualTo("Active");
            assertThat(document.getValue().toEntity().getGender()).isEqualTo("Other");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @ParameterizedTest
    @CsvSource({"男,Active", "Male,正常", "Invalid,Expired", "Female,Invalid"})
    void invalidEnumsAreRejectedBeforeCreateOrUpdateWrites(String gender, String status) {
        DriverInformation request = new DriverInformation();
        request.setDriverId(1L);
        request.setGender(gender);
        request.setStatus(status);
        assertThatThrownBy(() -> service.createDriver(request)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("取值无效");
        assertThatThrownBy(() -> service.updateDriver(request)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(mapper, index, crypto);
    }

    @ParameterizedTest
    @CsvSource({"Male,Active", "Female,Suspended", "Other,Revoked", "Other,Expired"})
    void canonicalEnumsCanBeCreated(String gender, String status) {
        DriverInformation request = new DriverInformation();
        request.setDriverId(1L);
        request.setGender(gender);
        request.setStatus(status);
        when(mapper.selectById(1L)).thenReturn(request);
        assertThat(service.createDriver(request)).isSameAs(request);
        verify(mapper).insert(request);
    }
}
