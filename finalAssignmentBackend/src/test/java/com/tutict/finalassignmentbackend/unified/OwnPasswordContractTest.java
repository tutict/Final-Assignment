package com.tutict.finalassignmentbackend.unified;
import com.tutict.finalassignmentbackend.service.admin.SysUserService;
import com.tutict.finalassignmentbackend.entity.admin.SysUser;
import com.tutict.finalassignmentbackend.mapper.admin.SysUserMapper;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.repository.SysUserSearchRepository;
import com.tutict.finalassignmentbackend.security.crypto.SensitiveDataPersistenceService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class OwnPasswordContractTest {
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final SysUserService service = spy(new SysUserService(mock(SysUserMapper.class), mock(SysRequestHistoryMapper.class),
            mock(SysUserSearchRepository.class), encoder, mock(SensitiveDataPersistenceService.class)));
    @Test void passwordChangePreservesRawWhitespaceAndQuotes() {
        doReturn(new SysUser()).when(service).findByUsername("owner");
        service.updateOwnPassword("owner", "  abcdefgh  ");
        verify(encoder).encode("  abcdefgh  ");
        service.updateOwnPassword("owner", "\"abcdefgh\"");
        verify(encoder).encode("\"abcdefgh\"");
    }
    @Test void passwordChangeRejectsValuesExceedingUtf8Limit() {
        doReturn(new SysUser()).when(service).findByUsername("owner");
        assertThatThrownBy(() -> service.updateOwnPassword("owner", "界".repeat(25))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(encoder);
    }
}
