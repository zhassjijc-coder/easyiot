package com.easyiot.service;

import com.easyiot.auth.LoginUser;
import com.easyiot.auth.UserContext;
import com.easyiot.common.BizException;
import com.easyiot.entity.Dashboard;
import com.easyiot.mapper.DashboardMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DashboardServiceTest {
    private final DashboardMapper dashboards = mock(DashboardMapper.class);
    private final ObjectMapper json = new ObjectMapper();
    private final DashboardService service = new DashboardService(dashboards, json);
    private static final String VALID_WIDGET = "{\"i\":\"sensor-1\",\"type\":\"valueCard\",\"title\":\"Temperature\",\"x\":0,\"y\":0,\"w\":6,\"h\":4}";

    @BeforeEach void login() { UserContext.set(new LoginUser(2L, "user", "USER")); }
    @AfterEach void logout() { UserContext.clear(); }

    private Dashboard existing(long owner) {
        Dashboard dashboard = new Dashboard(); dashboard.setId(8L); dashboard.setName("Dashboard");
        dashboard.setOwnerUserId(owner); dashboard.setWidgetsJson("[" + VALID_WIDGET + "]");
        when(dashboards.selectById(8L)).thenReturn(dashboard); return dashboard;
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[null]", "[{\"i\":\"one\",\"type\":\"bad\"}]",
            "[{\"i\":\"one\",\"type\":\"valueCard\",\"title\":\"T\",\"x\":-1,\"y\":0,\"w\":6,\"h\":4}]",
            "[{\"i\":\"one\",\"type\":\"valueCard\",\"title\":\"T\",\"x\":0,\"y\":0,\"w\":0,\"h\":4}]"})
    void rejectsMalformedWidgetsBeforeReplacingSavedDashboard(String input) throws Exception {
        Dashboard existing = existing(2L); Dashboard body = new Dashboard(); body.setName("Changed"); body.setWidgets(json.readTree(input));
        assertThatThrownBy(() -> service.update(8L, body)).isInstanceOf(BizException.class);
        assertThat(existing.getName()).isEqualTo("Dashboard"); assertThat(existing.getWidgetsJson()).isEqualTo("[" + VALID_WIDGET + "]");
        verify(dashboards, never()).updateById(any(Dashboard.class));
    }

    @Test
    void rejectsDuplicateWidgetIdsAndBlankNames() throws Exception {
        Dashboard body = new Dashboard(); body.setName(" ");
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        body.setName("Dashboard"); body.setWidgets(json.readTree("[" + VALID_WIDGET + "," + VALID_WIDGET + "]"));
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("重复");
        verify(dashboards, never()).insert(any(Dashboard.class));
    }

    @Test
    void userCannotModifyAnotherOwnersDashboardButAdminCan() throws Exception {
        existing(1L); Dashboard body = new Dashboard(); body.setWidgets(json.readTree("[" + VALID_WIDGET + "]"));
        assertThatThrownBy(() -> service.update(8L, body)).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo(403));
        assertThatThrownBy(() -> service.delete(8L)).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo(403));
        UserContext.set(new LoginUser(1L, "admin", "ADMIN"));
        assertThat(service.update(8L, body).getWidgets()).hasSize(1);
        assertThat(json.writeValueAsString(service.getById(8L))).doesNotContain("widgetsJson");
        verify(dashboards).updateById(any(Dashboard.class));
    }
}
