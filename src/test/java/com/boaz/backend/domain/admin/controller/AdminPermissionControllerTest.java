package com.boaz.backend.domain.admin.controller;

import com.boaz.backend.domain.admin.dto.response.AdminPermissionDefaultsResponse;
import com.boaz.backend.domain.admin.dto.response.AdminPermissionResponse;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.domain.admin.service.AdminPermissionService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@WebMvcTest(
    value = AdminPermissionController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
class AdminPermissionControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean AdminPermissionService adminPermissionService;

    private UsernamePasswordAuthenticationToken masterAuth() {
        return AuthFixtures.adminAuth(1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);
    }

    private AdminPermissionResponse permissionResponse() {
        Admin target = AuthFixtures.admin(42L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
        AdminPermissionOverride grant = AdminPermissionOverride.builder()
                .adminId(42L).permission(Permission.CONTENT_WRITE)
                .effect(AdminPermissionOverride.Effect.GRANT).grantedBy(1L).build();
        return AdminPermissionResponse.of(target, null,
                Set.of(Permission.HOST_ACCOUNT_READ), List.of(grant),
                Set.of(Permission.HOST_ACCOUNT_READ, Permission.CONTENT_WRITE));
    }

    // ──────────────────────────────────────────────
    // ADMIN-10: GET /api/v1/admin/permissions/defaults
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-10 GET /api/v1/admin/permissions/defaults")
    class GetDefaults {

        @Test
        @DisplayName("TC-004 200 + combinations[].{role, team_name, permissions}, catalog[].{permission, display_name, customizable}")
        void shape() throws Exception {
            when(adminPermissionService.getDefaults()).thenReturn(new AdminPermissionDefaultsResponse(
                    List.of(new AdminPermissionDefaultsResponse.Combination(
                            Admin.Role.HOST, Admin.TeamName.그룹리더, Set.of(Permission.ADMIN_ACCOUNT_SELF_WRITE))),
                    List.of(new AdminPermissionDefaultsResponse.CatalogItem(
                            Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE))));

            mockMvc.perform(get("/api/v1/admin/permissions/defaults")
                            .with(authentication(AuthFixtures.adminAuth(9L, Admin.Role.HOST, Admin.TeamName.그룹리더))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.combinations[0].role").value("HOST"))
                    .andExpect(jsonPath("$.data.combinations[0].team_name").value("그룹리더"))
                    .andExpect(jsonPath("$.data.combinations[0].permissions[0]").value("ADMIN_ACCOUNT_SELF_WRITE"))
                    .andExpect(jsonPath("$.data.catalog[0].permission").value("ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE"))
                    .andExpect(jsonPath("$.data.catalog[0].display_name").isNotEmpty())
                    .andExpect(jsonPath("$.data.catalog[0].customizable").value(false));
        }

        @Test
        @DisplayName("TC-005 미인증 → 401")
        void unauthorized() throws Exception {
            mockMvc.perform(get("/api/v1/admin/permissions/defaults"))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-11: GET /api/v1/admin/accounts/{id}/permissions
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-11 GET /api/v1/admin/accounts/{id}/permissions")
    class GetPermissions {

        @Test
        @DisplayName("TC-005 200 + 명세서 응답 필드")
        void shape() throws Exception {
            when(adminPermissionService.getPermissions(42L)).thenReturn(permissionResponse());

            mockMvc.perform(get("/api/v1/admin/accounts/42/permissions").with(authentication(masterAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.admin_id").value(42))
                    .andExpect(jsonPath("$.data.name").value("name42"))
                    .andExpect(jsonPath("$.data.display_name").value("name42"))
                    .andExpect(jsonPath("$.data.role").value("TEAM"))
                    .andExpect(jsonPath("$.data.team_name").value("운영지원팀"))
                    .andExpect(jsonPath("$.data.is_leader").value(false))
                    .andExpect(jsonPath("$.data.base_permissions[0]").value("HOST_ACCOUNT_READ"))
                    .andExpect(jsonPath("$.data.overrides[0].permission").value("CONTENT_WRITE"))
                    .andExpect(jsonPath("$.data.overrides[0].effect").value("GRANT"))
                    .andExpect(jsonPath("$.data.effective_permissions[0]").value("CONTENT_WRITE"))
                    .andExpect(jsonPath("$.data.effective_permissions[1]").value("HOST_ACCOUNT_READ"));
        }

        @Test
        @DisplayName("TC-006 없거나 삭제된 계정 → 404 ADMIN_NOT_FOUND")
        void notFound() throws Exception {
            when(adminPermissionService.getPermissions(999L)).thenThrow(new CustomException(ErrorCode.ADMIN_NOT_FOUND));

            mockMvc.perform(get("/api/v1/admin/accounts/999/permissions").with(authentication(masterAuth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("ADMIN_NOT_FOUND"));
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-12: PUT /api/v1/admin/accounts/{id}/permissions
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-12 PUT /api/v1/admin/accounts/{id}/permissions")
    class UpdatePermissions {

        @Test
        @DisplayName("TC-008 정상 저장 → 200 + 계정별 권한 조회와 같은 응답")
        void success() throws Exception {
            when(adminPermissionService.updatePermissions(eq(42L), any(), any())).thenReturn(permissionResponse());

            mockMvc.perform(put("/api/v1/admin/accounts/42/permissions")
                            .with(authentication(masterAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"overrides\":[{\"permission\":\"CONTENT_WRITE\",\"effect\":\"GRANT\"}]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.admin_id").value(42))
                    .andExpect(jsonPath("$.data.overrides[0].permission").value("CONTENT_WRITE"));
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "{}",
                "{\"overrides\":null}",
                "{\"overrides\":[null]}",
                "{\"overrides\":[{\"effect\":\"GRANT\"}]}",
                "{\"overrides\":[{\"permission\":\"CONTENT_WRITE\"}]}",
                "{\"overrides\":[{\"permission\":\"NOT_A_PERMISSION\",\"effect\":\"GRANT\"}]}",
                "{\"overrides\":[{\"permission\":\"CONTENT_WRITE\",\"effect\":\"ALLOW\"}]}",
                "{\"overrides\":[{\"permission\":7,\"effect\":\"GRANT\"}]}",
                "{\"overrides\":[{\"permission\":\"CONTENT_WRITE\",\"effect\":\"GRANT\",\"granted_by\":1}]}",
                "{\"overrides\":[],\"admin_id\":42}"
        })
        @DisplayName("TC-009 overrides 누락·null, null 항목, permission·effect 누락·잘못된 값, DTO에 없는 필드 → 400 INVALID_INPUT_VALUE")
        void invalidBody(String body) throws Exception {
            mockMvc.perform(put("/api/v1/admin/accounts/42/permissions")
                            .with(authentication(masterAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            verifyNoInteractions(adminPermissionService);
        }

        @Test
        @DisplayName("TC-010 본인·MASTER·HOST 대상 → 403 ACCESS_DENIED")
        void accessDenied() throws Exception {
            when(adminPermissionService.updatePermissions(eq(1L), any(), any()))
                    .thenThrow(new CustomException(ErrorCode.ACCESS_DENIED));

            mockMvc.perform(put("/api/v1/admin/accounts/1/permissions")
                            .with(authentication(masterAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"overrides\":[]}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }

        @Test
        @DisplayName("TC-011 미인증 → 401")
        void unauthorized() throws Exception {
            mockMvc.perform(put("/api/v1/admin/accounts/42/permissions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"overrides\":[]}"))
                    .andExpect(status().isUnauthorized());
        }
    }
}
