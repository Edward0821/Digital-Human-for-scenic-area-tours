package com.scenic.digitalhuman.service;

import com.scenic.digitalhuman.entity.SysDict;

import java.util.List;

/**
 * 通用字典服务（卡 A-3 / 契约 DICT-1）。
 */
public interface DictService {

    /** 按类型取启用状态的字典项，按 sort 升序（下拉展示顺序） */
    List<SysDict> listByType(String dictType);
}
