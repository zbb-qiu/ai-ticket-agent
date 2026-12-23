package com.itops.ticket.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.enums.Role;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 解析 Authorization: Bearer <token>，把 LoginUser（含权限点）与 authorities 放入 SecurityContext。
 * authorities = ROLE_{角色码} + 权限点编码列表，供 @PreAuthorize("hasAuthority('ticket:assign')") 使用。
 */
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtUtils jwtUtils;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            chain.doFilter(request, response);
            return;
        }

        String token = header.substring(BEARER_PREFIX.length()).trim();
        try {
            Claims claims = jwtUtils.parseToken(token);
            Long userId = Long.valueOf(claims.getSubject());
            String username = claims.get("username", String.class);
            Number roleClaim = (Number) claims.get("role");
            int role = roleClaim == null ? Role.EMPLOYEE : roleClaim.intValue();
            Number deptClaim = (Number) claims.get("deptId");
            Long deptId = deptClaim == null ? null : deptClaim.longValue();

            Set<String> perms = new HashSet<>();
            Object permsClaim = claims.get("perms");
            if (permsClaim instanceof List<?> list) {
                for (Object p : list) {
                    if (p != null) {
                        perms.add(String.valueOf(p));
                    }
                }
            }

            LoginUser loginUser = new LoginUser(userId, username, role, deptId, perms);
            List<SimpleGrantedAuthority> authorities = new ArrayList<>();
            String roleCode = Role.codeOf(role);
            authorities.add(new SimpleGrantedAuthority("ROLE_" + (roleCode == null ? "UNKNOWN" : roleCode)));
            perms.forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(loginUser, null, authorities);
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
        } catch (Exception e) {
            SecurityContextHolder.clearContext();
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(objectMapper.writeValueAsString(Result.fail(ResultCode.UNAUTHORIZED)));
            return;
        }

        chain.doFilter(request, response);
    }
}
