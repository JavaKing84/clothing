package com.yilian.clothing.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yilian.clothing.common.ResultCode;
import com.yilian.clothing.domain.model.Operator;
import io.jsonwebtoken.JwtException;
import com.yilian.clothing.domain.repository.SupportRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 认证过滤器：Bearer Token → {@link AuthContext}。
 *
 * <p>三个容易写错的点，这里都显式处理：
 * <ol>
 *   <li><b>放行白名单</b>必须包含 OPTIONS 预检，否则浏览器跨域请求会在预检就被 401，
 *       前端只看到"CORS 错误"，根本看不到真正原因。</li>
 *   <li><b>权限从库里取</b>而不是从 token 里取：店主把店员降级后，下一个请求立刻生效。</li>
 *   <li><b>finally 清理 ThreadLocal</b>，防止线程复用导致越权。</li>
 * </ol></p>
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final SupportRepository supportRepository;
    private final ObjectMapper objectMapper;

    public JwtAuthFilter(JwtService jwtService, SupportRepository supportRepository, ObjectMapper objectMapper) {
        this.jwtService = jwtService;
        this.supportRepository = supportRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getServletPath();
        if ("GET".equals(request.getMethod()) && "/api/v1/auth/wechat/config".equals(path)) {
            return true;
        }
        return !path.startsWith("/api/") || ("POST".equals(request.getMethod())
                && PUBLIC_POSTS.contains(path));
    }

    /** 匿名可调的 POST：密码登录、微信 code 登录、微信绑定（绑定内部仍校验密码）。 */
    private static final Set<String> PUBLIC_POSTS = Set.of(
            "/api/v1/auth/login", "/api/v1/auth/wechat/login", "/api/v1/auth/wechat/bind");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            writeUnauthorized(response, ResultCode.UNAUTHORIZED);
            return;
        }
        final long userId;
        try {
            userId = Long.parseLong(jwtService.parse(header.substring(7)).getSubject());
        } catch (JwtException | IllegalArgumentException invalidToken) {
            writeUnauthorized(response, ResultCode.UNAUTHORIZED);
            return;
        }
        var user = supportRepository.findUserById(userId).filter(u -> u.enabled()).orElse(null);
        if (user == null) {
            writeUnauthorized(response, ResultCode.UNAUTHORIZED);
            return;
        }
        Set<String> perms = supportRepository.findPermissions(user.role().name());
        try {
            AuthContext.set(new Operator(user.id(), user.phone(), user.nickname(), user.role(), user.shopId(), perms));
            chain.doFilter(request, response);
        } finally {
            AuthContext.clear();
        }
    }

    private void writeUnauthorized(HttpServletResponse response, ResultCode rc) throws IOException {
        response.setStatus(rc.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", rc.code());
        body.put("msg", rc.msg());
        body.put("data", null);
        body.put("traceId", "");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
