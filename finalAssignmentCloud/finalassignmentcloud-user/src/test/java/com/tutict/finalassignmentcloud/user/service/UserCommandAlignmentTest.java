package com.tutict.finalassignmentcloud.user.service;

import com.tutict.finalassignmentcloud.entity.SysUser;
import com.tutict.finalassignmentcloud.user.mapper.SysUserMapper;
import com.tutict.finalassignmentcloud.user.mapper.SysRequestHistoryMapper;
import com.tutict.finalassignmentcloud.user.repository.SysUserSearchRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class UserCommandAlignmentTest {
    private final SysUserMapper mapper = mock(SysUserMapper.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final SysUserService service = new SysUserService(mapper, mock(SysRequestHistoryMapper.class),
            mock(SysUserSearchRepository.class), encoder);

    @Test void passwordPreservesWhitespaceAndLiteralQuotes() {
        SysUser current = user();
        when(mapper.selectOne(any())).thenReturn(current);
        when(mapper.update(isNull(), any())).thenReturn(1);
        String raw = "  \"password-2027\"  ";
        service.updateOwnPassword("alice", raw);
        verify(encoder).encode(raw);
    }
    @Test void multibytePasswordOverBcryptLimitIsRejectedBeforeWrite() {
        assertThrows(IllegalArgumentException.class, () -> service.updateOwnPassword("alice", "密".repeat(25)));
        verifyNoInteractions(mapper, encoder);
    }
    @Test void externalBcryptShapedPasswordIsStillRawInput() {
        SysUser request = user();
        String raw = "$2a$10$" + "A".repeat(53);
        request.setPassword(raw);
        when(encoder.encode(raw)).thenReturn("encoded-new-password");
        service.createSysUser(request);
        verify(encoder).encode(raw);
        assertEquals("encoded-new-password", request.getPassword());
    }
    private SysUser user() {
        SysUser user = new SysUser(); user.setUserId(1L); user.setUsername("alice");
        user.setPassword("existing-password"); user.setStatus("Active"); return user;
    }
}
