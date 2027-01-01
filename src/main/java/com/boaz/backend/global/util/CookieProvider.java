package com.boaz.backend.global.util;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;


@Component
public class CookieProvider {

    @Value("${cookie.same-site}")
    private String sameSite;

    @Value("${cookie.secure}")
    private boolean secure;

    // 예전에 Domain을 붙여 발급한 쿠키를 지울 때만 쓴다. 새 쿠키는 API 호스트에만 전송되도록 Domain 없이 발급한다.
    @Value("${cookie.legacy-domain}")
    private String legacyDomain;

    @Value("${jwt.refresh-token-expiration}")
    private long refreshTokenExpiration;

    private static final String ADMIN_REFRESH_TOKEN_COOKIE = "admin_refresh_token";
    private static final String USER_REFRESH_TOKEN_COOKIE = "user_refresh_token";

    // Admin Refresh Token 쿠키
    public void addAdminRefreshTokenCookie(HttpServletResponse response, String token) {
        addCookie(response, ADMIN_REFRESH_TOKEN_COOKIE, token, (int)(refreshTokenExpiration / 1000), sameSite);
    }

    public void expireAdminRefreshTokenCookie(HttpServletResponse response) {
        addCookie(response, ADMIN_REFRESH_TOKEN_COOKIE, "", 0, sameSite);
    }

    // User Refresh Token 쿠키
    public void addUserRefreshTokenCookie(HttpServletResponse response, String token) {
        addCookie(response, USER_REFRESH_TOKEN_COOKIE, token, (int)(refreshTokenExpiration / 1000), sameSite);
    }

    public void expireUserRefreshTokenCookie(HttpServletResponse response) {
        addCookie(response, USER_REFRESH_TOKEN_COOKIE, "", 0, sameSite);
    }

    // OAuth state 쿠키 — SameSite=Lax 고정 (OAuth 콜백은 외부 도메인에서 오므로 Strict 불가)
    public void addOAuth2StateCookie(HttpServletResponse response, String name, String value, int maxAge) {
        addCookie(response, name, value, maxAge, "Lax");
    }

    public void deleteOAuth2StateCookie(HttpServletResponse response, String name) {
        addCookie(response, name, "", 0, "Lax");
    }

    private void addCookie(HttpServletResponse response, String name, String value, int maxAge, String sameSite) {
        response.addHeader("Set-Cookie", buildCookieHeader(name, value, maxAge, sameSite));
        // 이름이 같아도 Domain이 다르면 별개의 쿠키라 함께 전송된다. 예전 쿠키를 지워야 새 쿠키 대신 읽히지 않는다.
        if (StringUtils.hasText(legacyDomain)) {
            response.addHeader("Set-Cookie", buildCookieHeader(name, "", 0, sameSite) + "; Domain=" + legacyDomain);
        }
    }

    private String buildCookieHeader(String name, String value, int maxAge, String sameSite) {
        StringBuilder sb = new StringBuilder();
        sb.append(name).append("=").append(value).append("; ");
        sb.append("Max-Age=").append(maxAge).append("; ");
        sb.append("Path=/; ");
        sb.append("HttpOnly; ");
        if (secure) sb.append("Secure; ");
        sb.append("SameSite=").append(sameSite);
        return sb.toString();
    }
}
