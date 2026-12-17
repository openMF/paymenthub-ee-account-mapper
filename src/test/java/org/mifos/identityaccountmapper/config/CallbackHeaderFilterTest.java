package org.mifos.identityaccountmapper.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** PHEE-483: the GovStack spec's header is X-Callback-URL; account-mapper read only X-CallbackURL. */
class CallbackHeaderFilterTest {

    private static HttpServletRequest filtered(MockHttpServletRequest request) throws Exception {
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();
        new CallbackHeaderFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set((HttpServletRequest) req));
        return seen.get();
    }

    @Test
    void theSpecHeaderReachesTheControllersAsXCallbackUrl() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/accountLookup");
        request.addHeader("X-Callback-URL", "https://payer.example/callback");

        HttpServletRequest seen = filtered(request);

        assertThat(seen.getHeader("X-CallbackURL")).isEqualTo("https://payer.example/callback");
        assertThat(seen.getHeader("x-callbackurl")).isEqualTo("https://payer.example/callback");
        assertThat(Collections.list(seen.getHeaders("X-CallbackURL"))).containsExactly("https://payer.example/callback");
        assertThat(Collections.list(seen.getHeaderNames())).contains("X-CallbackURL", "X-Callback-URL");
    }

    @Test
    void theOldHeaderStillWorks_andWinsWhenBothAreSent() throws Exception {
        MockHttpServletRequest old = new MockHttpServletRequest("POST", "/accountLookup");
        old.addHeader("X-CallbackURL", "https://old.example/cb");
        assertThat(filtered(old).getHeader("X-CallbackURL")).isEqualTo("https://old.example/cb");

        MockHttpServletRequest both = new MockHttpServletRequest("POST", "/accountLookup");
        both.addHeader("X-CallbackURL", "https://old.example/cb");
        both.addHeader("X-Callback-URL", "https://spec.example/cb");
        assertThat(filtered(both).getHeader("X-CallbackURL")).isEqualTo("https://old.example/cb");
    }

    @Test
    void withNeitherHeaderNothingIsAdded() throws Exception {
        assertThat(filtered(new MockHttpServletRequest("POST", "/accountLookup")).getHeader("X-CallbackURL")).isNull();
    }

    @Test
    void aBlankOldHeaderDoesntHideTheSpecHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/accountLookup");
        request.addHeader("X-CallbackURL", "");
        request.addHeader("X-Callback-URL", "https://spec.example/cb");
        assertThat(filtered(request).getHeader("X-CallbackURL")).isEqualTo("https://spec.example/cb");
    }
}
