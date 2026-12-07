package com.easyiot.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.easyiot.auth.LoginUser;
import com.easyiot.auth.UserContext;
import com.easyiot.common.BizException;
import com.easyiot.entity.CloudScene;
import com.easyiot.mapper.CloudSceneMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CloudSceneServiceTest {
    private final CloudSceneMapper scenes = mock(CloudSceneMapper.class);
    private final ObjectMapper json = new ObjectMapper();
    private final CloudSceneService service = new CloudSceneService(scenes, json);

    @BeforeAll
    static void initializeLambdaMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "cloud-scene-test"), CloudScene.class);
    }

    @BeforeEach
    void login() {
        UserContext.set(new LoginUser(2L, "user", "USER"));
        doAnswer(invocation -> {
            CloudScene scene = invocation.getArgument(0);
            scene.setId(8L);
            return 1;
        }).when(scenes).insert(any(CloudScene.class));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private CloudScene body() {
        CloudScene scene = new CloudScene();
        scene.setName("  Factory overview  ");
        return scene;
    }

    private ObjectNode document() {
        ObjectNode document = json.createObjectNode();
        document.put("version", 1).put("width", 1440).put("height", 900)
                .put("background", "#ffffff").put("showGrid", true);
        document.putArray("components").add(component("sensor-1", "metric"));
        return document;
    }

    private ObjectNode component(String id, String type) {
        return json.createObjectNode().put("id", id).put("type", type)
                .put("x", 40).put("y", 60).put("width", 240).put("height", 160)
                .put("title", "Temperature").put("deviceId", 3).put("propertyKey", "temperature")
                .put("unit", "°C").put("min", 0).put("max", 100).put("precision", 1);
    }

    private CloudScene existing(long owner) {
        CloudScene scene = body();
        scene.setId(8L); scene.setOwnerUserId(owner); scene.setCreatedAt(123L);
        scene.setDocumentJson(document().toString());
        when(scenes.selectById(8L)).thenReturn(scene);
        return scene;
    }

    @Test
    void createsDefaultCanvasAndIgnoresClientOwnerAndTimestamps() {
        CloudScene body = body();
        body.setOwnerUserId(1L); body.setCreatedAt(1L); body.setUpdatedAt(1L);
        CloudScene result = service.create(body);
        assertThat(result.getId()).isEqualTo(8L);
        assertThat(result.getOwnerUserId()).isEqualTo(2L);
        assertThat(result.getName()).isEqualTo("Factory overview");
        assertThat(result.getCreatedAt()).isGreaterThan(1L).isEqualTo(result.getUpdatedAt());
        assertThat(result.getDocument().path("width").asInt()).isEqualTo(1440);
        assertThat(result.getDocument().path("height").asInt()).isEqualTo(900);
        assertThat(result.getDocument().path("components").isArray()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"metric", "gauge", "ring", "thermometer", "level", "line", "bar", "area",
            "status", "indicator", "alarmList", "dataTable", "clock", "text", "image", "rectangle",
            "pipe", "pump", "valve", "fan", "motor", "conveyor", "switch", "button"})
    void preservesDocumentAndBindingsForEverySupportedComponent(String type) {
        CloudScene body = body();
        ObjectNode document = document();
        ((ObjectNode) document.path("components").get(0)).put("type", type)
                .put("rotation", 90).put("command", "setProperty").put("commandValue", true);
        body.setDocument(document);
        assertThat(service.create(body).getDocument()).isEqualTo(document);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{}", "{\"version\":2}", "{\"version\":1.5}",
            "{\"version\":1,\"width\":0,\"height\":900,\"background\":\"white\",\"showGrid\":true,\"components\":[]}"})
    void rejectsMalformedDocumentsBeforeInsertion(String document) throws Exception {
        CloudScene body = body(); body.setDocument(json.readTree(document));
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        verify(scenes, never()).insert(any(CloudScene.class));
    }

    @Test
    void rejectsDuplicateIdsTooManyComponentsAndUnknownTypes() {
        CloudScene body = body();
        ObjectNode document = document();
        ((com.fasterxml.jackson.databind.node.ArrayNode) document.path("components")).add(component("sensor-1", "gauge"));
        body.setDocument(document);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("重复");
        document = document();
        document.withArray("components").removeAll();
        for (int i = 0; i < 201; i++) document.withArray("components").add(component("sensor-" + i, "metric"));
        body.setDocument(document);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("200");
        document = document(); ((ObjectNode) document.path("components").get(0)).put("type", "script");
        body.setDocument(document);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("组件类型");
        verify(scenes, never()).insert(any(CloudScene.class));
    }

    @Test
    void rejectsOffCanvasNonFiniteAndInvalidNumericBindings() {
        CloudScene body = body(); ObjectNode document = document(); body.setDocument(document);
        ObjectNode component = (ObjectNode) document.path("components").get(0);
        component.put("x", 1300);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("范围");
        component.put("x", 40).put("width", Double.NaN);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("有限数值");
        component.put("width", 240).put("deviceId", -1);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("deviceId");
        component.put("deviceId", 3).put("precision", 1.5);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("precision");
        component.put("precision", 1).put("max", 0);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("min");
        verify(scenes, never()).insert(any(CloudScene.class));
    }

    @Test
    void rejectsFractionalCanvasAndComponentsSmallerThanEditorLimits() {
        CloudScene body = body(); ObjectNode document = document(); body.setDocument(document);
        document.put("width", 1440.5);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("整数");
        document.put("width", 1440).put("height", 900.5);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("整数");
        document.put("height", 900);
        ObjectNode component = (ObjectNode) document.path("components").get(0);
        component.put("width", 31);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("width");
        component.put("width", 32).put("height", 23);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("height");
        verify(scenes, never()).insert(any(CloudScene.class));
        component.put("height", 24);
        assertThat(service.create(body).getDocument()).isEqualTo(document);
    }

    @ParameterizedTest
    @ValueSource(strings = {"white", "#fff", "#12345g", "#12345678", ""})
    void rejectsBackgroundFormatsUnsupportedByEditor(String background) {
        CloudScene body = body(); ObjectNode document = document(); document.put("background", background); body.setDocument(document);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        verify(scenes, never()).insert(any(CloudScene.class));
    }

    @Test
    void requiresStringTitleButAcceptsEmptyTitleAndUppercaseBackground() {
        CloudScene body = body(); ObjectNode document = document(); body.setDocument(document);
        ObjectNode component = (ObjectNode) document.path("components").get(0);
        component.remove("title");
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("title");
        component.put("title", 42);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("title");
        component.put("title", "x".repeat(129));
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("title");
        verify(scenes, never()).insert(any(CloudScene.class));
        component.put("title", ""); document.put("background", "#ABCDEF");
        assertThat(service.create(body).getDocument()).isEqualTo(document);
    }

    @Test
    void validatesNameDescriptionAndUpdateBeforeChangingPersistedEntity() {
        CloudScene body = body(); body.setName("  ");
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        body.setName("x".repeat(129));
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        body.setName("Valid"); body.setDescription("x".repeat(513));
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        CloudScene existing = existing(2L);
        body.setDescription(null); body.setDocument(json.createArrayNode());
        assertThatThrownBy(() -> service.update(8L, body)).isInstanceOf(BizException.class);
        assertThat(existing.getName()).isEqualTo("  Factory overview  ");
        verify(scenes, never()).updateById(any(CloudScene.class));
    }

    @Test
    void ownerCanUpdatePartialMetadataWithoutLosingDocumentOrChangingOwner() {
        CloudScene existing = existing(2L);
        String documentJson = existing.getDocumentJson();
        CloudScene body = new CloudScene(); body.setName("Updated"); body.setOwnerUserId(1L);
        CloudScene result = service.update(8L, body);
        assertThat(result.getName()).isEqualTo("Updated");
        assertThat(result.getOwnerUserId()).isEqualTo(2L);
        assertThat(result.getCreatedAt()).isEqualTo(123L);
        assertThat(result.getDocumentJson()).isEqualTo(documentJson);
        verify(scenes).updateById(existing);
    }

    @Test
    void ownerCanGetAndDeleteOwnScene() {
        existing(2L);
        assertThat(service.getById(8L).getDocument()).isEqualTo(document());
        service.delete(8L);
        verify(scenes).deleteById(8L);
    }

    @Test
    void deniesOtherUsersReadUpdateAndDelete() {
        existing(1L);
        assertForbidden(() -> service.getById(8L));
        assertForbidden(() -> service.update(8L, body()));
        assertForbidden(() -> service.delete(8L));
        verify(scenes, never()).updateById(any(CloudScene.class));
        verify(scenes, never()).deleteById(anyLong());
    }

    @Test
    void adminCanReadUpdateAndDeleteOtherUsersScene() {
        CloudScene existing = existing(2L);
        UserContext.set(new LoginUser(1L, "admin", "ADMIN"));
        assertThat(service.getById(8L).getOwnerUserId()).isEqualTo(2L);
        service.update(8L, body()); service.delete(8L);
        verify(scenes).updateById(existing); verify(scenes).deleteById(8L);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void listsOnlyCurrentUsersScenesWhileAdminListsAll() {
        when(scenes.selectList(any())).thenReturn(List.of());
        service.listVisible();
        ArgumentCaptor<LambdaQueryWrapper<CloudScene>> captor = ArgumentCaptor.forClass((Class) LambdaQueryWrapper.class);
        verify(scenes).selectList(captor.capture());
        LambdaQueryWrapper<CloudScene> wrapper = captor.getValue();
        assertThat(wrapper.getSqlSegment()).contains("owner_user_id");
        assertThat(wrapper.getParamNameValuePairs()).containsValue(2L);
        reset(scenes); when(scenes.selectList(any())).thenReturn(List.of());
        UserContext.set(new LoginUser(1L, "admin", "ADMIN"));
        service.listVisible(); verify(scenes).selectList(captor.capture());
        assertThat(captor.getValue().getSqlSegment()).doesNotContain("owner_user_id");
    }

    @Test
    void requiresLoginBeforeDatabaseAccessAndReturnsNotFoundForMissingScene() {
        UserContext.clear();
        assertThatThrownBy(() -> service.getById(8L)).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo(401));
        assertThatThrownBy(() -> service.create(body())).isInstanceOf(BizException.class);
        assertThatThrownBy(service::listVisible).isInstanceOf(BizException.class);
        verify(scenes, never()).selectById(anyLong());
        UserContext.set(new LoginUser(2L, "user", "USER"));
        assertThatThrownBy(() -> service.getById(99L)).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo(404));
    }

    private void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo(403));
    }
}
