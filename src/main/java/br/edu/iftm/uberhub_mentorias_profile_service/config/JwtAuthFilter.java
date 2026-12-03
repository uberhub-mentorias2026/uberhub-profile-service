package br.edu.iftm.uberhub_mentorias_profile_service.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.json.JsonParser;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Validates HMAC-SHA JWT tokens issued by auth-service using JWT_SECRET.
 * Rejects refresh tokens when presented as access tokens.
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final String jwtSecret;
    private final JsonParser jsonParser = JsonParserFactory.getJsonParser();

    public JwtAuthFilter(
            @Value("${jwt.secret:${JWT_SECRET:uberhub-mentorias-default-dev-jwt-secret-key-2026}}") String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            authenticateIfValidJwt(token);
        }

        filterChain.doFilter(request, response);
    }

    private void authenticateIfValidJwt(String token) {
        if (token.isEmpty() || jwtSecret == null || jwtSecret.isBlank()) {
            return;
        }

        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return;
        }

        try {
            Map<String, Object> header = decodeJson(parts[0]);
            String alg = String.valueOf(header.getOrDefault("alg", ""));
            String macAlg = switch (alg) {
                case "HS256" -> "HmacSHA256";
                case "HS384" -> "HmacSHA384";
                case "HS512" -> "HmacSHA512";
                default -> null;
            };
            if (macAlg == null) {
                return;
            }

            Mac mac = Mac.getInstance(macAlg);
            mac.init(new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), macAlg));
            byte[] expectedSig = mac.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2]);

            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return;
            }

            Map<String, Object> payload = decodeJson(parts[1]);

            if ("refresh".equalsIgnoreCase(String.valueOf(payload.get("token_type")))) {
                return;
            }

            Object expObj = payload.get("exp");
            if (expObj instanceof Number exp && Instant.now().getEpochSecond() >= exp.longValue()) {
                return;
            }

            String sub = payload.get("sub") != null ? String.valueOf(payload.get("sub")) : null;
            String userId = payload.get("userId") != null ? String.valueOf(payload.get("userId")) : sub;
            if (userId == null || userId.isBlank()) {
                return;
            }

            List<SimpleGrantedAuthority> authorities = extractRoles(payload.get("roles"), payload.get("role"));
            UsernamePasswordAuthenticationToken auth =
                    new UsernamePasswordAuthenticationToken(userId, sub, authorities);
            SecurityContextHolder.getContext().setAuthentication(auth);
        } catch (Exception ignored) {
            // Non-JWT bearer tokens (e.g. Firebase ID tokens for /api/profile/me) are handled downstream.
        }
    }

    private Map<String, Object> decodeJson(String base64Url) {
        byte[] decoded = Base64.getUrlDecoder().decode(base64Url);
        return jsonParser.parseMap(new String(decoded, StandardCharsets.UTF_8));
    }

    private List<SimpleGrantedAuthority> extractRoles(Object rolesClaim, Object roleClaim) {
        Object raw = rolesClaim != null ? rolesClaim : roleClaim;
        List<SimpleGrantedAuthority> authorities = new ArrayList<>();

        if (raw instanceof Collection<?> collection) {
            for (Object item : collection) {
                addNormalizedRole(authorities, String.valueOf(item));
            }
        } else if (raw != null) {
            for (String part : String.valueOf(raw).split(",")) {
                addNormalizedRole(authorities, part);
            }
        }

        if (authorities.isEmpty()) {
            authorities.add(new SimpleGrantedAuthority("ROLE_MENTEE"));
        }
        return authorities;
    }

    private void addNormalizedRole(List<SimpleGrantedAuthority> target, String role) {
        String normalized = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        if (!normalized.isEmpty()) {
            target.add(new SimpleGrantedAuthority(
                    normalized.startsWith("ROLE_") ? normalized : "ROLE_" + normalized));
        }
    }
}
