package com.tutict.finalassignmentcloud.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tutict.finalassignmentcloud.auth.client.AuditLogClient;
import com.tutict.finalassignmentcloud.auth.client.DriverClient;
import com.tutict.finalassignmentcloud.auth.client.RoleClient;
import com.tutict.finalassignmentcloud.auth.client.UserClient;
import com.tutict.finalassignmentcloud.auth.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentcloud.auth.exception.UsernameAlreadyExistsException;
import com.tutict.finalassignmentcloud.auth.reliability.RegistrationIdempotencyService;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserCreateRequest;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserProfile;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserView;
import com.tutict.finalassignmentcloud.entity.SysRole;
import com.tutict.finalassignmentcloud.entity.SysUser;
import com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

class AuthWsServiceRegistrationTest {

    private UserClient userClient;
    private RoleClient roleClient;
    private RegistrationIdempotencyService registrationIdempotency;
    private AuthWsService service;

    @BeforeEach
    void setUp() {
        userClient = mock(UserClient.class);
        roleClient = mock(RoleClient.class);
        registrationIdempotency = mock(RegistrationIdempotencyService.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(anyString())).thenReturn("encoded-hash");
        DriverClient driverClient = mock(DriverClient.class);
        com.tutict.finalassignmentcloud.entity.DriverInformation driver = new com.tutict.finalassignmentcloud.entity.DriverInformation();
        driver.setDriverId(1L);
        when(driverClient.findOrCreateLinkedDriver(any())).thenReturn(driver);
        service = new AuthWsService(mock(TokenProvider.class),
                mock(AuditLogClient.class),
                userClient,
                roleClient,
                driverClient,
                passwordEncoder,
                mock(RefreshTokenService.class),
                mock(TokenBlacklistService.class),
                registrationIdempotency);
    }

    @Test
    void replayedRequestReturnsTheOriginalResultWithoutCreatingTheUser() {
        doThrow(new IdempotencyReplayException("already processed"))
                .when(registrationIdempotency).reserve(anyString(), anyString(), anyString());

        assertEquals("CREATED", service.registerUser(request("alice", "s3cret-2027", "key-1")));
        verify(userClient, never()).createUser(any());
    }

    @Test
    void existingUsernameIsRejectedWithADedicatedError() {
        when(userClient.getAuthenticationView("alice")).thenReturn(authenticationView("alice"));

        assertThrows(UsernameAlreadyExistsException.class,
                () -> service.registerUser(request("alice", "s3cret-2027", "key-1")));
    }

    @Test
    void conflictingIdempotencyKeyIsNotSwallowed() {
        doThrow(new IdempotencyConflictException("reused with another payload"))
                .when(registrationIdempotency).reserve(anyString(), anyString(), anyString());

        assertThrows(IdempotencyConflictException.class,
                () -> service.registerUser(request("alice", "s3cret-2027", "key-1")));
    }

    @Test
    void successfulRegistrationMarksTheLedgerAsSucceeded() {
        stubSuccessfulCreation();

        assertEquals("CREATED", service.registerUser(request("alice", "s3cret-2027", "key-1")));
        verify(registrationIdempotency).markSuccess("key-1", 7L);
    }

    @Test
    void registrationWithoutIdempotencyKeySkipsTheLedger() {
        stubSuccessfulCreation();

        assertEquals("CREATED", service.registerUser(request("alice", "s3cret-2027", null)));
        verify(registrationIdempotency, never()).reserve(anyString(), anyString(), anyString());
    }

    @Test
    void roleResolutionFailureHappensBeforeUserCreation() {
        when(userClient.getAuthenticationView("alice")).thenReturn(null);
        when(userClient.createUser(any())).thenReturn(profile(7L, "alice"));
        when(roleClient.getByCode("USER")).thenReturn(null);
        when(roleClient.create(any())).thenThrow(new RuntimeException("role service down"));

        assertThrows(RuntimeException.class, () -> service.registerUser(request("alice", "s3cret-2027", "key-1")));

        verify(userClient, never()).createUser(any());
    }

    @Test
    void registrationCreatesUserInactiveAndActivatesAfterRoleAssignment() {
        stubSuccessfulCreation();
        ArgumentCaptor<InternalUserCreateRequest> createCaptor =
                ArgumentCaptor.forClass(InternalUserCreateRequest.class);
        ArgumentCaptor<SysUser> updateCaptor = ArgumentCaptor.forClass(SysUser.class);

        assertEquals("CREATED", service.registerUser(request("alice", "s3cret-2027", "key-1")));

        verify(userClient).createUser(createCaptor.capture());
        assertEquals("Inactive", createCaptor.getValue().getStatus());
        verify(userClient).updateUser(eq(7L), updateCaptor.capture());
        assertEquals("Active", updateCaptor.getValue().getStatus());

        InOrder order = inOrder(userClient, roleClient);
        order.verify(roleClient).create(any());
        order.verify(userClient).createUser(any());
        order.verify(userClient).addUserRole(eq(7L), any());
        order.verify(userClient).updateUser(eq(7L), any());
    }

    @Test
    void roleAssignmentFailureDeactivatesCreatedUserAndSkipsSuccessMarker() {
        when(userClient.getAuthenticationView("alice")).thenReturn(null);
        when(userClient.createUser(any())).thenReturn(profile(7L, "alice"));
        SysRole role = new SysRole();
        role.setRoleId(3);
        role.setRoleCode("USER");
        when(roleClient.getByCode("USER")).thenReturn(role);
        when(userClient.addUserRole(eq(7L), any())).thenThrow(new RuntimeException("user service down"));

        assertThrows(RuntimeException.class, () -> service.registerUser(request("alice", "s3cret-2027", "key-1")));

        verify(userClient).updateUser(eq(7L), argThat(user -> user != null && "Inactive".equals(user.getStatus())));
        verify(registrationIdempotency, never()).markSuccess(anyString(), anyLong());
    }

    @Test
    void activationFailurePropagatesWithoutMarkingRegistrationSucceeded() {
        stubSuccessfulCreation();
        when(userClient.updateUser(eq(7L), any())).thenThrow(new RuntimeException("user service down"));

        assertThrows(RuntimeException.class, () -> service.registerUser(request("alice", "s3cret-2027", "key-1")));

        verify(registrationIdempotency, never()).markSuccess(anyString(), anyLong());
    }

    @Test
    void registerUserDoesNotOpenLocalTransactionAroundRemoteCalls() throws Exception {
        Method method = AuthWsService.class.getMethod("registerUser", AuthWsService.RegisterRequest.class);

        assertNull(method.getAnnotation(Transactional.class),
                "local transaction must not span remote registration side effects");
    }

    private void stubSuccessfulCreation() {
        when(userClient.getAuthenticationView("alice")).thenReturn(null);
        when(userClient.createUser(any())).thenReturn(profile(7L, "alice"));
        SysRole role = new SysRole();
        role.setRoleId(3);
        role.setRoleCode("USER");
        when(roleClient.create(any())).thenReturn(role);
    }

    private static AuthWsService.RegisterRequest request(String username, String password, String idempotencyKey) {
        AuthWsService.RegisterRequest request = new AuthWsService.RegisterRequest();
        request.setUsername(username);
        request.setPassword(password);
        request.setRole("USER");
        request.setIdempotencyKey(idempotencyKey);
        return request;
    }

    private static InternalUserProfile profile(Long userId, String username) {
        InternalUserProfile profile = new InternalUserProfile();
        profile.setUserId(userId);
        profile.setUsername(username);
        return profile;
    }

    private static InternalUserView authenticationView(String username) {
        InternalUserView view = new InternalUserView();
        view.setUsername(username);
        return view;
    }
}
