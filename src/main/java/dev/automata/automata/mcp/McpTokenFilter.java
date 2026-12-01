package dev.automata.automata.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Requires {@code Authorization: Bearer <token>} on the MCP endpoints. The token is never logged. */
public class McpTokenFilter extends OncePerRequestFilter {

    private final String token;

    public McpTokenFilter(String token) {
        this.token = token;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(req.getMethod())
                || McpTokenCheck.isAuthorized(req.getHeader("Authorization"), token)) {
            chain.doFilter(req, res);
            return;
        }
        res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        res.setHeader("WWW-Authenticate", "Bearer");
        res.setContentType("text/plain");
        res.getWriter().write("Unauthorized");
    }
}
