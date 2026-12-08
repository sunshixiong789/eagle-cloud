package com.eagle.system.dictionary.interfaces.dto.request;

import com.eagle.system.dictionary.application.command.CreateDictCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateDictRequest(

        @NotNull(message = "字典类型不能为空")
        String dictType,

        @NotBlank(message = "字典名称不能为空")
        @Size(max = 100)
        String dictName,

        @Size(max = 255)
        String description,

        @Size(max = 500)
        String remarks
) {
    /** 转换为应用层创建命令。 */
    public CreateDictCommand toCommand() {
        return new CreateDictCommand(dictType, dictName, description, remarks);
    }
}
