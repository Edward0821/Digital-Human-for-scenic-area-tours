package com.scenic.digitalhuman.validation;

import com.scenic.digitalhuman.common.GlobalExceptionHandler;
import com.scenic.digitalhuman.controller.AuthController;
import com.scenic.digitalhuman.controller.DictController;
import com.scenic.digitalhuman.controller.PermController;
import com.scenic.digitalhuman.controller.QaController;
import com.scenic.digitalhuman.controller.RecommendController;
import com.scenic.digitalhuman.controller.SearchController;
import com.scenic.digitalhuman.controller.SpotController;
import com.scenic.digitalhuman.service.AuthService;
import com.scenic.digitalhuman.service.CaptchaService;
import com.scenic.digitalhuman.service.DictService;
import com.scenic.digitalhuman.service.PermissionService;
import com.scenic.digitalhuman.service.QaHotQuestionService;
import com.scenic.digitalhuman.service.QaService;
import com.scenic.digitalhuman.service.RecognizeService;
import com.scenic.digitalhuman.service.RecommendService;
import com.scenic.digitalhuman.service.SearchService;
import com.scenic.digitalhuman.service.SpotService;
import com.scenic.digitalhuman.service.TtsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 卡 D-1：接口参数校验边界 MockMvc 单测（standalone 模式）。
 *
 * 设计口径：
 * - MockMvcBuilders.standaloneSetup 不起 Spring 上下文——DB/Redis/Kafka 全部隔离，
 *   服务层用 Mockito mock，只验证「Controller 入参校验 + GlobalExceptionHandler 分支」这一层；
 * - 边界口径与 Apifox 反例用例一一对应（同一套口径，两层验证：单测在代码层、Apifox 在部署层）；
 * - 错误码断言：10001（BAD_PARAM），禁止漏网到 50000（卡 A-2 的验收口径）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("卡 D-1：参数校验边界 MockMvc 单测")
class ParamValidationMockMvcTest {

    @Mock private SpotService spotService;
    @Mock private RecommendService recommendService;
    @Mock private DictService dictService;
    @Mock private SearchService searchService;
    @Mock private PermissionService permissionService;
    @Mock private QaService qaService;
    @Mock private QaHotQuestionService hotQuestionService;
    @Mock private RecognizeService recognizeService;
    @Mock private TtsService ttsService;
    @Mock private AuthService authService;
    @Mock private CaptchaService captchaService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(
                        new SpotController(spotService),
                        new RecommendController(recommendService),
                        new DictController(dictService),
                        new SearchController(searchService),
                        new PermController(permissionService),
                        new QaController(qaService, hotQuestionService, recognizeService, ttsService),
                        new AuthController(authService, captchaService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    // ---- SPOT-1 分页边界（BUG-001 修复回归，口径与 Apifox 反例一致） ----

    @Test
    @DisplayName("SPOT-1 page=0 → 10001（BUG-001 回归）")
    void spotList_pageZero_rejected() throws Exception {
        mvc.perform(get("/api/v1/scenic-spots").param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("page 从 1 开始，size 范围 1~100"));
    }

    @Test
    @DisplayName("SPOT-1 page=-1 → 10001")
    void spotList_negativePage_rejected() throws Exception {
        mvc.perform(get("/api/v1/scenic-spots").param("page", "-1").param("size", "10"))
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    @DisplayName("SPOT-1 size=101 → 10001")
    void spotList_oversize_rejected() throws Exception {
        mvc.perform(get("/api/v1/scenic-spots").param("page", "1").param("size", "101"))
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    @DisplayName("SPOT-1 合法分页 → code=0，service 被正确调用")
    void spotList_valid_passThrough() throws Exception {
        when(spotService.list(null, 1, 10, null)).thenReturn(Map.of(
                "total", 4, "has_more", false, "list", List.of()));
        mvc.perform(get("/api/v1/scenic-spots").param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        verify(spotService).list(null, 1, 10, null);
    }

    // ---- REC-1 推荐参数边界 ----

    @Test
    @DisplayName("REC-1 空 sessionId → 10001")
    void recommend_blankSession_rejected() throws Exception {
        mvc.perform(get("/api/v1/recommend").param("size", "6"))
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("sessionId 不能为空"));
    }

    @Test
    @DisplayName("REC-1 size=51 → 10001")
    void recommend_oversize_rejected() throws Exception {
        mvc.perform(get("/api/v1/recommend").param("sessionId", "s1").param("size", "51"))
                .andExpect(jsonPath("$.code").value(10001));
    }

    // ---- DICT-1 类型白名单（卡 A-3 新增接口） ----

    @Test
    @DisplayName("DICT-1 白名单外类型 → 10001")
    void dict_unknownType_rejected() throws Exception {
        mvc.perform(get("/api/v1/dicts/HACK_TYPE"))
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    @DisplayName("DICT-1 合法类型 → code=0 返回字典项")
    void dict_validType_ok() throws Exception {
        when(dictService.listByType("INTEREST_TAG")).thenReturn(List.of());
        mvc.perform(get("/api/v1/dicts/INTEREST_TAG"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.list").isArray());
    }

    // ---- GlobalExceptionHandler 卡 A-2 新增分支 ----

    @Test
    @DisplayName("缺少必填参数 /search 不带 q → 10001 带字段名")
    void search_missingParam_10001WithFieldName() throws Exception {
        mvc.perform(get("/api/v1/search"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("缺少必填参数 [q]"));
    }

    @Test
    @DisplayName("路径参数类型不匹配 /roles/abc → 10001 带字段名与期望类型")
    void perm_roleIdTypeMismatch_10001WithFieldName() throws Exception {
        mvc.perform(get("/api/v1/roles/abc/permissions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("参数 [roleId] 类型错误，期望 Long"));
    }

    @Test
    @DisplayName("请求体 JSON 格式错误 POST /qa → 10001")
    void qa_badJsonBody_10001() throws Exception {
        mvc.perform(post("/api/v1/qa").contentType(MediaType.APPLICATION_JSON).content("{bad json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("请求体 JSON 格式错误"));
    }

    // ---- DTO JSR-380 注解校验（MethodArgumentNotValidException 分支） ----

    @Test
    @DisplayName("AUTH-1 空 username → 10001「用户名不能为空」")
    void auth_register_blankUsername_10001() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"Passw0rd!23\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("用户名不能为空"));
    }

    @Test
    @DisplayName("AUTH-1 缺 body 字段密码 → 10001「密码不能为空」")
    void auth_register_blankPassword_10001() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"qa_ok\",\"password\":\"\"}"))
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("密码不能为空"));
    }

    @Test
    @DisplayName("AUTH-1 邮箱格式非法 → 10001「邮箱格式不正确」（API 直调防绕过：前端正则的后端镜像）")
    void auth_register_badEmail_10001() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"qa_ok\",\"password\":\"Passw0rd!23\",\"email\":\"not-an-email\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("邮箱格式不正确"));
    }

    @Test
    @DisplayName("AUTH-1 密码过短（<6）→ 10001「密码长度 6~64 位」")
    void auth_register_shortPassword_10001() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"qa_ok\",\"password\":\"123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("密码长度 6~64 位"));
    }

    @Test
    @DisplayName("AUTH-1 用户名过长（>50）→ 10001「用户名长度 3~50 字符」")
    void auth_register_longUsername_10001() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + "u".repeat(51) + "\",\"password\":\"Passw0rd!23\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("用户名长度 3~50 字符"));
    }

    @Test
    @DisplayName("AUTH-1 合法注册 → code=0（service 被调用）")
    void auth_register_valid_passThrough() throws Exception {
        when(authService.register(anyString(), anyString(), any(), any()))
                .thenReturn(Map.of("user_id", "1"));
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"qa_ok\",\"password\":\"Passw0rd!23\",\"nickname\":\"测试\",\"email\":\"a@b.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        verify(authService).register("qa_ok", "Passw0rd!23", "测试", "a@b.com");
    }

    @Test
    @DisplayName("QA-1 问题超 500 字 → 10002（BAD_PAYLOAD 精确口径，不用 @Size 的原因）")
    void qa_ask_oversizedQuestion_10002() throws Exception {
        String longQuestion = "问".repeat(501);
        mvc.perform(post("/api/v1/qa")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"question\":\"" + longQuestion + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.message").value("问题不能为空且不能超过 500 字"));
    }

    @Test
    @DisplayName("QA-1 交互类型非法 → 10003（BAD_FORMAT）")
    void qa_ask_badInteractionType_10003() throws Exception {
        mvc.perform(post("/api/v1/qa")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"question\":\"乐山大佛多高？\",\"interactionType\":\"BOGUS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10003));
    }

    @Test
    @DisplayName("QA-1 空 question → 10001（DTO @NotBlank 先拦）")
    void qa_ask_blankQuestion_10001() throws Exception {
        mvc.perform(post("/api/v1/qa")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"question\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("问题不能为空"));
    }

    @Test
    @DisplayName("SEARCH-1 合法搜索透传（服务 mock，验证链路）")
    void search_valid_passThrough() throws Exception {
        when(searchService.search(anyString(), anyInt(), anyInt())).thenReturn(Map.of("total", 1L));
        mvc.perform(get("/api/v1/search").param("q", "大佛").param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }
}
