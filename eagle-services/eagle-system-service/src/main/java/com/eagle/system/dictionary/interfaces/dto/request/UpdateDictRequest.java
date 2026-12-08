package com.eagle.system.dictionary.interfaces.dto.request;

import com.eagle.system.dictionary.application.command.UpdateDictCommand;
import jakarta.validation.constraints.Size;

/**
 * 更新字典请求
 * <p>
 * 字段为 null 表示「不修改」。
 */
public record UpdateDictRequest(

        @Size(max = 100)
        String dictName,

        @Size(max = 255)
        String description,

        @Size(max = 500)
        String remarks
) {
    /** 转换为应用层更新命令。 */
    public UpdateDictCommand toCommand() {
        return new UpdateDictCommand(dictName, description, remarks);
    }
}
