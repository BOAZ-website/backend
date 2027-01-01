package com.boaz.backend.global.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class CookieProviderTest {

    private final CookieProvider cookieProvider = new CookieProvider();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(cookieProvider, "sameSite", "Strict");
        ReflectionTestUtils.setField(cookieProvider, "secure", true);
        ReflectionTestUtils.setField(cookieProvider, "legacyDomain", "example.com");
        ReflectionTestUtils.setField(cookieProvider, "refreshTokenExpiration", 604_800_000L);
    }

    @Test
    @DisplayName("Refresh Token 쿠키는 Domain 없이 발급하고 예전 Domain 쿠키를 지운다")
    void addRefreshTokenCookie() {
        cookieProvider.addUserRefreshTokenCookie(response, "user-token");
        cookieProvider.addAdminRefreshTokenCookie(response, "admin-token");

        assertThat(response.getHeaders("Set-Cookie")).containsExactly(
                "user_refresh_token=user-token; Max-Age=604800; Path=/; HttpOnly; Secure; SameSite=Strict",
                "user_refresh_token=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Strict; Domain=example.com",
                "admin_refresh_token=admin-token; Max-Age=604800; Path=/; HttpOnly; Secure; SameSite=Strict",
                "admin_refresh_token=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Strict; Domain=example.com"
        );
    }

    @Test
    @DisplayName("로그아웃하면 새 쿠키와 예전 Domain 쿠키를 모두 지운다")
    void expireRefreshTokenCookie() {
        cookieProvider.expireUserRefreshTokenCookie(response);
        cookieProvider.expireAdminRefreshTokenCookie(response);

        assertThat(response.getHeaders("Set-Cookie")).containsExactly(
                "user_refresh_token=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Strict",
                "user_refresh_token=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Strict; Domain=example.com",
                "admin_refresh_token=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Strict",
                "admin_refresh_token=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Strict; Domain=example.com"
        );
    }

    @Test
    @DisplayName("OAuth 상태 쿠키는 SameSite=Lax를 유지한다")
    void oAuth2StateCookie() {
        cookieProvider.addOAuth2StateCookie(response, "state", "value", 180);

        assertThat(response.getHeaders("Set-Cookie")).containsExactly(
                "state=value; Max-Age=180; Path=/; HttpOnly; Secure; SameSite=Lax",
                "state=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax; Domain=example.com"
        );
    }

    @Test
    @DisplayName("예전 Domain 설정이 비어 있으면 쿠키를 하나만 보낸다")
    void withoutLegacyDomain() {
        ReflectionTestUtils.setField(cookieProvider, "legacyDomain", "");

        cookieProvider.addUserRefreshTokenCookie(response, "user-token");

        assertThat(response.getHeaders("Set-Cookie")).containsExactly(
                "user_refresh_token=user-token; Max-Age=604800; Path=/; HttpOnly; Secure; SameSite=Strict"
        );
    }
}
