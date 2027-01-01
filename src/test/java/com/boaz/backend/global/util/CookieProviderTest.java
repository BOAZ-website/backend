package com.boaz.backend.global.util;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class CookieProviderTest {

    private final CookieProvider cookieProvider = new CookieProvider();
    // MockHttpServletResponse는 Set-Cookie를 파싱해 다시 만들므로 원문을 비교하려고 mock을 쓴다.
    private final HttpServletResponse response = mock(HttpServletResponse.class);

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

        assertThat(setCookies()).containsExactly(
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

        assertThat(setCookies()).containsExactly(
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

        assertThat(setCookies()).containsExactly(
                "state=value; Max-Age=180; Path=/; HttpOnly; Secure; SameSite=Lax",
                "state=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax; Domain=example.com"
        );
    }

    @Test
    @DisplayName("예전 Domain 설정이 비어 있으면 쿠키를 하나만 보낸다")
    void withoutLegacyDomain() {
        ReflectionTestUtils.setField(cookieProvider, "legacyDomain", "");

        cookieProvider.addUserRefreshTokenCookie(response, "user-token");

        assertThat(setCookies()).containsExactly(
                "user_refresh_token=user-token; Max-Age=604800; Path=/; HttpOnly; Secure; SameSite=Strict"
        );
    }

    private List<String> setCookies() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(response, atLeastOnce()).addHeader(eq("Set-Cookie"), captor.capture());
        return captor.getAllValues();
    }
}
