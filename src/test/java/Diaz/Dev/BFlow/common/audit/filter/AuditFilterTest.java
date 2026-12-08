package Diaz.Dev.BFlow.common.audit.filter;

import bflow.auth.services.CurrentUserService;
import bflow.common.audit.filter.AuditFilter;
import bflow.common.audit.service.ServiceAudit;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AuditFilterTest {
    private ServiceAudit serviceAudit;
    private CurrentUserService currentUserService;
    private AuditFilter filter;
    private Authentication authentication;
    private UUID userId;

    @BeforeEach
    void setUp() {
        serviceAudit = mock(ServiceAudit.class);
        currentUserService = mock(CurrentUserService.class);
        filter = new AuditFilter(serviceAudit, currentUserService);
        authentication = mock(Authentication.class);
        userId = UUID.randomUUID();
        when(currentUserService.getCurrentUserId(authentication)).thenReturn(userId);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsAgentWriteWithDefaultsAndResponseStatus() throws Exception {
        MockHttpServletRequest request = request("POST", "/api/v1/expenses/7");
        request.addHeader("X-BFlow-Channel", "mcp");
        request.addHeader("X-BFlow-Actor-Type", " ");
        request.addHeader("X-Correlation-Id", "corr-123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response,
                (req, res) -> ((HttpServletResponse) res).setStatus(202));

        verify(serviceAudit).record(userId, "AGENT", "MCP", "POST",
                "/api/v1/expenses/7", "EXPENSES", 202, "corr-123");
    }

    @Test
    void recordsWebWritesAsUserAndUsesTheMatchingResourceName() throws Exception {
        MockHttpServletRequest request = request("PATCH", "/api/v1/transfers/9");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response,
                (req, res) -> ((HttpServletResponse) res).setStatus(403));

        verify(serviceAudit).record(userId, "USER", "WEB", "PATCH",
                "/api/v1/transfers/9", "TRANSFERS", 403, null);
    }

    @Test
    void skipsReadsUnrelatedPathsAndUnauthenticatedWrites() throws Exception {
        filter.doFilter(request("GET", "/api/v1/expenses"),
                new MockHttpServletResponse(), (req, res) -> { });
        filter.doFilter(request("POST", "/api/v1/plans"),
                new MockHttpServletResponse(), (req, res) -> { });
        SecurityContextHolder.clearContext();
        filter.doFilter(request("DELETE", "/api/v1/wallets/2"),
                new MockHttpServletResponse(), (req, res) -> { });

        verifyNoInteractions(serviceAudit);
        verify(currentUserService, never()).getCurrentUserId(authentication);
    }

    private static MockHttpServletRequest request(final String method,
                                                   final String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        return request;
    }
}
