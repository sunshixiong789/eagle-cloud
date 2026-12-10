package com.eagle.system.dictionary.domain.model.enums;

import com.eagle.common.exception.ErrorCode;

/**
 * 字典错误码
 */
public enum DictErrorCode implements ErrorCode {

    DICT_NOT_FOUND(20004, "error.dict.not_found", "字典不存在"),
    DICT_ITEM_NOT_FOUND(20009, "error.dict.item_not_found", "字典项不存在"),
    DICT_TYPE_INVALID(20010, "error.dict.type_invalid", "字典类型无效"),
    DICT_ITEM_HAS_CHILDREN(20011, "error.dict.item_has_children", "请先移除子字典项");

    private final ErrorCode.Meta meta;

    DictErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override
    public ErrorCode.Meta meta() {
        return meta;
    }
}
