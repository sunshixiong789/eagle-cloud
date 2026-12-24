package com.eagle.system.dictionary.interfaces.controller;

import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.system.dictionary.application.service.DictApplicationService;
import com.eagle.system.dictionary.interfaces.dto.request.CreateDictItemRequest;
import com.eagle.system.dictionary.interfaces.dto.request.CreateDictRequest;
import com.eagle.system.dictionary.interfaces.dto.request.UpdateDictItemRequest;
import com.eagle.system.dictionary.interfaces.dto.request.UpdateDictRequest;
import com.eagle.system.dictionary.interfaces.dto.response.DictItemResponse;
import com.eagle.system.dictionary.interfaces.dto.response.DictResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 字典管理控制器
 * <p>
 * 字典项作为字典聚合内的子实体，其接口嵌套在字典资源下：
 * {@code /api/dicts/{dictId}/items}
 *
 * @author sunshixiong
 */
@Tag(name = "字典管理", description = "字典及字典项的增删改查")
@RestController
@RequestMapping("dicts")
@RequiredArgsConstructor
public class DictController {

    private final DictApplicationService dictApplicationService;

    // ==================== 字典操作 ====================

    @Operation(summary = "创建字典", description = "创建新的字典",
            responses = {
                    @ApiResponse(responseCode = "201", description = "创建成功"),
                    @ApiResponse(responseCode = "400", description = "DICT_TYPE_INVALID(20010)")
            })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public DictResponse createDict(@Valid @RequestBody CreateDictRequest request) {
        return DictResponse.of(dictApplicationService.createDict(request.toCommand()));
    }

    @Operation(summary = "更新字典", description = "更新指定字典信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "更新成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004)")
            })
    @PutMapping("/{id}")
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public DictResponse updateDict(@Parameter(description = "字典ID") @PathVariable Long id,
                                   @Valid @RequestBody UpdateDictRequest request) {
        return DictResponse.of(dictApplicationService.updateDict(id, request.toCommand()));
    }

    @Operation(summary = "删除字典", description = "删除指定字典",
            responses = {
                    @ApiResponse(responseCode = "204", description = "删除成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004)")
            })
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void deleteDict(@Parameter(description = "字典ID") @PathVariable Long id) {
        dictApplicationService.deleteDict(id);
    }

    @Operation(summary = "查询字典详情", description = "根据 ID 获取字典详细信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "查询成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004)")
            })
    @GetMapping("/{id}")
    public DictResponse getDictById(@Parameter(description = "字典ID") @PathVariable Long id) {
        return DictResponse.of(dictApplicationService.getDictById(id));
    }

    @Operation(summary = "查询字典列表", description = "分页查询所有字典")
    @GetMapping
    public Page<DictResponse> queryDict(@ParameterObject
                                        @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
                                        @PageableDefault Pageable pageable) {
        return dictApplicationService.queryDict(pageable).map(DictResponse::of);
    }

    @Operation(summary = "根据类型查询字典", description = "根据字典类型获取字典信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "查询成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004)")
            })
    @GetMapping("/type/{dictType}")
    public DictResponse getDictByType(@Parameter(description = "字典类型") @PathVariable String dictType) {
        return DictResponse.of(dictApplicationService.getDictByType(dictType));
    }

    @Operation(summary = "批量查询字典", description = "根据多个字典类型批量查询")
    @GetMapping("/types")
    public List<DictResponse> getDictByTypes(@Parameter(description = "字典类型列表") @RequestParam List<String> dictTypes) {
        if (dictTypes.isEmpty() || dictTypes.size() > 50) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        // 规范化去重并排序，消除无序排列与重复参数导致的缓存键膨胀。
        List<String> normalized = dictTypes.stream()
                .filter(type -> type != null && !type.isBlank())
                .distinct()
                .sorted()
                .toList();
        if (normalized.isEmpty()) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        return dictApplicationService.getDictByTypes(normalized).stream()
                .map(DictResponse::of)
                .toList();
    }

    @Operation(summary = "启用字典", description = "启用指定的字典",
            responses = {
                    @ApiResponse(responseCode = "204", description = "启用成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004)")
            })
    @PatchMapping("/{id}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void activateDict(@Parameter(description = "字典ID") @PathVariable Long id) {
        dictApplicationService.activateDict(id);
    }

    @Operation(summary = "禁用字典", description = "禁用指定的字典",
            responses = {
                    @ApiResponse(responseCode = "204", description = "禁用成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004)")
            })
    @PatchMapping("/{id}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void deactivateDict(@Parameter(description = "字典ID") @PathVariable Long id) {
        dictApplicationService.deactivateDict(id);
    }

    // ==================== 字典项操作（嵌套资源）====================

    @Operation(summary = "创建字典项", description = "父项必须属于本字典；parentId 为 null 或 0 表示顶级",
            responses = {
                    @ApiResponse(responseCode = "201", description = "创建成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004) / DICT_ITEM_NOT_FOUND(20009)")
            })
    @PostMapping("/{dictId}/items")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public DictItemResponse createDictItem(@Parameter(description = "字典ID") @PathVariable Long dictId,
                                           @Valid @RequestBody CreateDictItemRequest request) {
        return DictItemResponse.of(dictApplicationService.createDictItem(dictId, request.toCommand()));
    }

    @Operation(summary = "更新字典项", description = "更新指定字典项信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "更新成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004) / DICT_ITEM_NOT_FOUND(20009)")
            })
    @PutMapping("/{dictId}/items/{itemId}")
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public DictItemResponse updateDictItem(@Parameter(description = "字典ID") @PathVariable Long dictId,
                                           @Parameter(description = "字典项ID") @PathVariable Long itemId,
                                           @Valid @RequestBody UpdateDictItemRequest request) {
        return DictItemResponse.of(dictApplicationService.updateDictItem(dictId, itemId, request.toCommand()));
    }

    @Operation(summary = "删除字典项", description = "删除叶子项；仍有子项时返回 409",
            responses = {
                    @ApiResponse(responseCode = "204", description = "删除成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004) / DICT_ITEM_NOT_FOUND(20009)"),
                    @ApiResponse(responseCode = "409", description = "DICT_ITEM_HAS_CHILDREN(20011)")
            })
    @DeleteMapping("/{dictId}/items/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void deleteDictItem(@Parameter(description = "字典ID") @PathVariable Long dictId,
                               @Parameter(description = "字典项ID") @PathVariable Long itemId) {
        dictApplicationService.deleteDictItem(dictId, itemId);
    }

    @Operation(summary = "查询字典项详情", description = "根据 ID 获取字典项详细信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "查询成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004) / DICT_ITEM_NOT_FOUND(20009)")
            })
    @GetMapping("/{dictId}/items/{itemId}")
    public DictItemResponse getDictItemById(@Parameter(description = "字典ID") @PathVariable Long dictId,
                                            @Parameter(description = "字典项ID") @PathVariable Long itemId) {
        return DictItemResponse.of(dictApplicationService.getDictItemById(dictId, itemId));
    }

    @Operation(summary = "查询字典项列表", description = "获取指定字典下的所有字典项")
    @GetMapping("/{dictId}/items")
    public List<DictItemResponse> queryDictItems(@Parameter(description = "字典ID") @PathVariable Long dictId) {
        return dictApplicationService.queryDictItems(dictId).stream()
                .map(DictItemResponse::of)
                .toList();
    }

    @Operation(summary = "启用字典项", description = "启用指定的字典项",
            responses = {
                    @ApiResponse(responseCode = "204", description = "启用成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004) / DICT_ITEM_NOT_FOUND(20009)")
            })
    @PatchMapping("/{dictId}/items/{itemId}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void activateDictItem(@Parameter(description = "字典ID") @PathVariable Long dictId,
                                 @Parameter(description = "字典项ID") @PathVariable Long itemId) {
        dictApplicationService.activateDictItem(dictId, itemId);
    }

    @Operation(summary = "禁用字典项", description = "禁用指定的字典项",
            responses = {
                    @ApiResponse(responseCode = "204", description = "禁用成功"),
                    @ApiResponse(responseCode = "404", description = "DICT_NOT_FOUND(20004) / DICT_ITEM_NOT_FOUND(20009)")
            })
    @PatchMapping("/{dictId}/items/{itemId}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void deactivateDictItem(@Parameter(description = "字典ID") @PathVariable Long dictId,
                                   @Parameter(description = "字典项ID") @PathVariable Long itemId) {
        dictApplicationService.deactivateDictItem(dictId, itemId);
    }
}
