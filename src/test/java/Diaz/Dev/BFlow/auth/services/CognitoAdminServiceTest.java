package Diaz.Dev.BFlow.auth.services;

import bflow.auth.services.CognitoAdminService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDeleteUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserStatusType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CognitoAdminServiceTest {
    private CognitoIdentityProviderClient cognitoClient;
    private CognitoAdminService service;

    @BeforeEach
    void setUp() {
        cognitoClient = mock(CognitoIdentityProviderClient.class);
        service = new CognitoAdminService(cognitoClient);
        ReflectionTestUtils.setField(service, "userPoolId", "pool-123");
    }

    @Test
    void setsPermanentPasswordForFederatedAccount() {
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(AdminGetUserResponse.builder()
                        .userStatus(UserStatusType.EXTERNAL_PROVIDER).build());

        service.setPermanentPassword("cognito-sub", "NewPassword123!");

        var request = org.mockito.ArgumentCaptor.forClass(
                AdminSetUserPasswordRequest.class);
        verify(cognitoClient).adminSetUserPassword(request.capture());
        assertTrue(request.getValue().permanent());
        assertEquals("NewPassword123!", request.getValue().password());
        assertEquals("pool-123", request.getValue().userPoolId());
    }

    @Test
    void rejectsPermanentPasswordForNonFederatedAccount() {
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(AdminGetUserResponse.builder()
                        .userStatus(UserStatusType.CONFIRMED).build());

        assertThrows(AccessDeniedException.class,
                () -> service.setPermanentPassword("cognito-sub", "password"));
        verify(cognitoClient, never())
                .adminSetUserPassword(any(AdminSetUserPasswordRequest.class));
    }

    @Test
    void deletionSkipsMissingSubjectAndIgnoresAlreadyDeletedCognitoUser() {
        service.deleteUser(" ");
        service.deleteUser("cognito-sub");

        verify(cognitoClient).adminDeleteUser(any(AdminDeleteUserRequest.class));
        when(cognitoClient.adminDeleteUser(any(AdminDeleteUserRequest.class)))
                .thenThrow(UserNotFoundException.builder().message("missing").build());
        service.deleteUser("already-gone");
    }
}
