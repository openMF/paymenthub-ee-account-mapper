package org.mifos.identityaccountmapper.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Accepts the GovStack spec's callback header, {@code X-Callback-URL}, as well as the {@code X-CallbackURL} this
 * service has always read (PHEE-483).
 *
 * <p>
 * The spec's identity-mapper API names the header {@code X-Callback-URL}; account-mapper read only
 * {@code X-CallbackURL}, so a spec-conformant caller was refused for a missing callback. A request that sends only the
 * spec's header is presented to the controllers with {@code X-CallbackURL} set to the same value. When both are sent,
 * {@code X-CallbackURL} is left as it is.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CallbackHeaderFilter extends OncePerRequestFilter {

    /** The header the GovStack spec names. */
    public static final String SPEC_HEADER = "X-Callback-URL";
    /** The header the controllers read. */
    public static final String LEGACY_HEADER = "X-CallbackURL";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String specValue = request.getHeader(SPEC_HEADER);
        // blank counts as absent, so an empty X-CallbackURL doesn't hide a real X-Callback-URL (review)
        if (!StringUtils.hasText(specValue) || StringUtils.hasText(request.getHeader(LEGACY_HEADER))) {
            chain.doFilter(request, response);
            return;
        }
        chain.doFilter(new WithLegacyHeader(request, specValue), response);
    }

    /** The request with {@code X-CallbackURL} added. Header names are matched without regard to case. */
    static final class WithLegacyHeader extends HttpServletRequestWrapper {

        private final String value;

        WithLegacyHeader(HttpServletRequest request, String value) {
            super(request);
            this.value = value;
        }

        @Override
        public String getHeader(String name) {
            return LEGACY_HEADER.equalsIgnoreCase(name) ? value : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return LEGACY_HEADER.equalsIgnoreCase(name) ? Collections.enumeration(List.of(value)) : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> names = new ArrayList<>(Collections.list(super.getHeaderNames()));
            names.add(LEGACY_HEADER);
            return Collections.enumeration(names);
        }
    }
}
