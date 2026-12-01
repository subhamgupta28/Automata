package dev.automata.automata.mcp;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Bearer-token protection for /sse and /mcp/**. Registered as a servlet filter that runs before
 * Spring Security, so it applies even though those paths are permitAll in SecurityConfiguration.
 * Fails closed: with auth enabled and no MCP_TOKEN set, every request is rejected.
 */
@Slf4j
@Configuration
public class McpSecurityConfig {

    @Bean
    public FilterRegistrationBean<McpTokenFilter> mcpTokenFilter(
            @Value("${automata.mcp.token:}") String token,
            @Value("${automata.mcp.auth.enabled:true}") boolean enabled) {
        if (enabled && token.isBlank()) {
            log.warn("MCP auth is enabled but MCP_TOKEN is empty: all /sse and /mcp requests will be rejected");
        }
        FilterRegistrationBean<McpTokenFilter> reg = new FilterRegistrationBean<>(new McpTokenFilter(token));
        reg.addUrlPatterns("/sse", "/sse/*", "/mcp/*");
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        reg.setEnabled(enabled);
        return reg;
    }
}
