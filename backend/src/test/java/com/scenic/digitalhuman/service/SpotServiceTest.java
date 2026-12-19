package com.scenic.digitalhuman.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.entity.ScenicSpot;
import com.scenic.digitalhuman.mapper.ScenicSpotMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 卡 D-2：SpotService 分页逻辑 Mockito 单测（隔离 MyBatis-Plus mapper）。
 *
 * 考点：单元测试要隔离外部依赖——mapper 全 mock，验证的是「分页兜底/截断、has_more 计算、
 * spot_id 防 2^53 字符串化、detail 边界」这些纯业务逻辑，不连数据库。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("卡 D-2：SpotService 分页逻辑单测")
class SpotServiceTest {

    @Mock
    private ScenicSpotMapper mapper;

    private ScenicSpot spot(long id) {
        ScenicSpot s = new ScenicSpot();
        s.setId(id);
        s.setName("乐山大佛");
        s.setIntro("intro");
        s.setImageUrl("http://x/y.png");
        s.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        return s;
    }

    @Test
    @DisplayName("page=0 兜底为 1（service 层双保险，Controller 校验漏网也不出错）")
    void list_pageZero_fallbackToOne() {
        SpotService service = new SpotService(mapper);
        ArgumentCaptor<Page<ScenicSpot>> captor = ArgumentCaptor.forClass(Page.class);
        when(mapper.selectPage(any(), any())).thenReturn(new Page<>(1, 10));

        service.list(null, 0, 10, null);

        verify(mapper).selectPage(captor.capture(), any());
        assertEquals(1, captor.getValue().getCurrent());
    }

    @Test
    @DisplayName("size=0 兜底为 10")
    void list_sizeZero_fallbackToTen() {
        SpotService service = new SpotService(mapper);
        ArgumentCaptor<Page<ScenicSpot>> captor = ArgumentCaptor.forClass(Page.class);
        when(mapper.selectPage(any(), any())).thenReturn(new Page<>(1, 10));

        service.list(null, 1, 0, null);

        verify(mapper).selectPage(captor.capture(), any());
        assertEquals(10, captor.getValue().getSize());
    }

    @Test
    @DisplayName("size=500 截断为 100（防 size 传 99999 拖库）")
    void list_oversize_clampedToHundred() {
        SpotService service = new SpotService(mapper);
        ArgumentCaptor<Page<ScenicSpot>> captor = ArgumentCaptor.forClass(Page.class);
        when(mapper.selectPage(any(), any())).thenReturn(new Page<>(1, 100));

        service.list(null, 1, 500, null);

        verify(mapper).selectPage(captor.capture(), any());
        assertEquals(100, captor.getValue().getSize());
    }

    @Test
    @DisplayName("has_more=true：当前页 < 总页数")
    void list_hasMoreTrue() {
        SpotService service = new SpotService(mapper);
        Page<ScenicSpot> page = new Page<>(1, 10);
        page.setRecords(List.of(spot(1)));
        page.setTotal(25);
        page.setPages(3);
        when(mapper.selectPage(any(), any())).thenReturn(page);

        Map<String, Object> out = service.list(null, 1, 10, null);

        assertEquals(25L, out.get("total"));
        assertTrue((Boolean) out.get("has_more"));
    }

    @Test
    @DisplayName("has_more=false：当前页 == 总页数")
    void list_hasMoreFalse() {
        SpotService service = new SpotService(mapper);
        Page<ScenicSpot> page = new Page<>(1, 10);
        page.setRecords(List.of(spot(1)));
        page.setTotal(2);
        page.setPages(1);
        when(mapper.selectPage(any(), any())).thenReturn(page);

        Map<String, Object> out = service.list(null, 1, 10, null);

        assertFalse((Boolean) out.get("has_more"));
    }

    @Test
    @DisplayName("spot_id 字符串化（防 2^53：Long 123 → \"123\"）")
    void list_spotIdAsString() {
        SpotService service = new SpotService(mapper);
        Page<ScenicSpot> page = new Page<>(1, 10);
        page.setRecords(List.of(spot(123)));
        page.setTotal(1);
        page.setPages(1);
        when(mapper.selectPage(any(), any())).thenReturn(page);

        Map<String, Object> out = service.list(null, 1, 10, null);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> list = (List<Map<String, Object>>) out.get("list");
        assertEquals("123", list.get(0).get("spot_id"));
    }

    @Test
    @DisplayName("detail 非数字 id → 10001（BAD_PARAM，带原值提示）")
    void detail_nonNumeric_10001() {
        SpotService service = new SpotService(mapper);
        BizException e = assertThrows(BizException.class, () -> service.detail("abc"));
        assertEquals(10001, e.getCode());
    }

    @Test
    @DisplayName("detail 不存在的 id → 20006（NOT_FOUND）")
    void detail_notFound_20006() {
        SpotService service = new SpotService(mapper);
        when(mapper.selectById(999L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.detail("999"));
        assertEquals(20006, e.getCode());
    }

    @Test
    @DisplayName("detail 正常 → 契约出参 spot_id 为字符串")
    void detail_ok() {
        SpotService service = new SpotService(mapper);
        when(mapper.selectById(123L)).thenReturn(spot(123));

        Map<String, Object> out = service.detail("123");

        assertEquals("123", out.get("spot_id"));
        assertEquals("乐山大佛", out.get("name"));
    }
}
