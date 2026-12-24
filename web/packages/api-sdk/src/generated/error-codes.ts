/**
 * 由 scripts/generate-api-sdk.mjs 基于后端 error-codes.json 自动生成，请勿手工编辑。
 * 同步命令：pnpm gen:api [--from-backend]
 */

export interface EagleErrorCodeMeta {
  readonly code: number;
  readonly name: string;
  readonly domain: string;
  readonly enumClass: string;
  readonly messageKey: string;
  readonly defaultMessage: string;
}

export const EAGLE_ERROR_CODE = {
  /** 请求参数错误 (error.common.invalid_parameter) */
  INVALID_PARAMETER: 400,
  /** 未授权，请先登录 (error.common.unauthorized) */
  UNAUTHORIZED: 401,
  /** 无权限访问 (error.common.forbidden) */
  FORBIDDEN: 403,
  /** 资源不存在 (error.common.not_found) */
  NOT_FOUND: 404,
  /** 请求方法不支持 (error.common.method_not_allowed) */
  METHOD_NOT_ALLOWED: 405,
  /** 请求冲突 (error.common.conflict) */
  CONFLICT: 409,
  /** 请求过于频繁，请稍后再试 (error.common.too_many_requests) */
  TOO_MANY_REQUESTS: 429,
  /** 服务器内部错误 (error.server.internal_error) */
  INTERNAL_SERVER_ERROR: 500,
  /** 服务暂时不可用 (error.server.service_unavailable) */
  SERVICE_UNAVAILABLE: 503,
  /** 用户不存在 (error.user.not_found) */
  USER_NOT_FOUND: 10001,
  /** 用户名不能为空 (error.user.username_required) */
  USERNAME_REQUIRED: 10007,
  /** 用户最多分配 10 个角色 (error.user.max_roles_exceeded) */
  MAX_ROLES_EXCEEDED: 10013,
  /** 初始化管理员用户不允许执行该操作 (error.user.admin_protected) */
  ADMIN_USER_PROTECTED: 10014,
  /** 账号 ID 不能为空 (error.user.account_id_required) */
  ACCOUNT_ID_REQUIRED: 10015,
  /** Token无效 (error.auth.invalid_token) */
  INVALID_TOKEN: 11001,
  /** Token已过期 (error.auth.token_expired) */
  TOKEN_EXPIRED: 11002,
  /** 验证码错误 (error.auth.invalid_captcha) */
  INVALID_CAPTCHA: 11003,
  /** 验证码已过期 (error.auth.captcha_expired) */
  CAPTCHA_EXPIRED: 11004,
  /** 登录尝试过于频繁，请30分钟后重试 (error.auth.login_blocked) */
  LOGIN_BLOCKED: 11005,
  /** openid 不能为空 (error.auth.openid_required) */
  OPENID_REQUIRED: 11006,
  /** webOpenid 不能为空 (error.auth.web_openid_required) */
  WEB_OPENID_REQUIRED: 11007,
  /** mpOpenid 不能为空 (error.auth.mp_openid_required) */
  MP_OPENID_REQUIRED: 11008,
  /** 微信登录 code 不能为空 (error.auth.wechat_code_required) */
  WECHAT_CODE_REQUIRED: 11009,
  /** 手机号不能为空 (error.auth.sms_phone_required) */
  SMS_PHONE_REQUIRED: 11010,
  /** 验证码不能为空 (error.auth.sms_code_required) */
  SMS_CODE_REQUIRED: 11011,
  /** 发送过于频繁，请60秒后重试 (error.auth.sms_rate_limit) */
  SMS_RATE_LIMIT: 11012,
  /** 短信发送失败 (error.auth.sms_send_failed) */
  SMS_SEND_FAILED: 11013,
  /** 微信登录失败 (error.auth.wechat_login_failed) */
  WECHAT_LOGIN_FAILED: 11014,
  /** 获取微信用户信息失败 (error.auth.wechat_user_info_failed) */
  WECHAT_USER_INFO_FAILED: 11015,
  /** 客户端不存在 (error.client.not_found) */
  CLIENT_NOT_FOUND: 11016,
  /** 客户端 ID 已存在 (error.client.already_exists) */
  CLIENT_ID_EXISTS: 11017,
  /** 客户端 ID 不能为空 (error.client.id_required) */
  CLIENT_ID_REQUIRED: 11018,
  /** 客户端名称不能为空 (error.client.name_required) */
  CLIENT_NAME_REQUIRED: 11019,
  /** 授权类型不能为空 (error.client.grant_type_required) */
  CLIENT_GRANT_TYPE_REQ: 11020,
  /** 客户端已被禁用 (error.client.disabled) */
  CLIENT_DISABLED: 11021,
  /** 账号不存在 (error.account.not_found) */
  ACCOUNT_NOT_FOUND: 11022,
  /** 账号已存在 (error.account.already_exists) */
  ACCOUNT_ALREADY_EXISTS: 11023,
  /** 账号已被锁定 (error.account.locked) */
  ACCOUNT_LOCKED: 11024,
  /** 账号未被锁定 (error.account.not_locked) */
  ACCOUNT_NOT_LOCKED: 11025,
  /** 密码不能为空 (error.account.password_required) */
  PASSWORD_REQUIRED: 11026,
  /** 新密码不能为空 (error.account.new_password_required) */
  NEW_PASSWORD_REQUIRED: 11027,
  /** 手机号不能为空 (error.account.phone_required) */
  PHONE_REQUIRED: 11028,
  /** 用户名不能为空 (error.account.username_required) */
  ACCOUNT_USERNAME_REQUIRED: 11029,
  /** 该手机号未绑定任何账号 (error.account.phone_not_bound) */
  PHONE_NOT_BOUND: 11030,
  /** 该手机号已绑定其他账号 (error.account.phone_already_bound) */
  PHONE_ALREADY_BOUND: 11031,
  /** 短信验证码错误或已过期 (error.auth.sms_code_invalid) */
  SMS_CODE_INVALID: 11032,
  /** 该账号已绑定手机号 (error.account.phone_already_set) */
  ACCOUNT_PHONE_ALREADY_SET: 11033,
  /** 账号已被冻结：{0} (error.account.frozen) */
  ACCOUNT_FROZEN: 11038,
  /** 账号未被冻结 (error.account.not_frozen) */
  ACCOUNT_NOT_FROZEN: 11039,
  /** 冻结到期时间必须晚于当前时间 (error.account.freeze_until_invalid) */
  ACCOUNT_FREEZE_UNTIL_INVALID: 11040,
  /** 该身份已被禁止访问 (error.auth.identity_blacklisted) */
  IDENTITY_BLACKLISTED: 11041,
  /** 当前 IP 已被禁止访问 (error.auth.ip_blacklisted) */
  IP_BLACKLISTED: 11042,
  /** 该黑名单条目已存在 (error.blacklist.duplicate) */
  BLACKLIST_DUPLICATE: 11043,
  /** 黑名单条目不存在 (error.blacklist.not_found) */
  BLACKLIST_NOT_FOUND: 11044,
  /** 初始化管理员账号不允许执行该操作 (error.account.admin_protected) */
  ADMIN_ACCOUNT_PROTECTED: 11045,
  /** 新手机号与当前手机号相同 (error.account.phone_not_changed) */
  PHONE_NOT_CHANGED: 11050,
  /** Apple identity token 不能为空 (error.auth.apple_identity_token_required) */
  APPLE_IDENTITY_TOKEN_REQUIRED: 11051,
  /** Apple nonce 不能为空 (error.auth.apple_nonce_required) */
  APPLE_NONCE_REQUIRED: 11052,
  /** Apple 登录凭证无效 (error.auth.apple_identity_invalid) */
  APPLE_IDENTITY_INVALID: 11053,
  /** Apple subject 不能为空 (error.auth.apple_subject_required) */
  APPLE_SUBJECT_REQUIRED: 11054,
  /** Apple authorization code 不能为空 (error.auth.apple_authorization_code_required) */
  APPLE_AUTHORIZATION_CODE_REQUIRED: 11055,
  /** Apple 登录服务尚未配置 (error.auth.apple_not_configured) */
  APPLE_NOT_CONFIGURED: 11056,
  /** Apple 授权码换票失败 (error.auth.apple_token_exchange_failed) */
  APPLE_TOKEN_EXCHANGE_FAILED: 11057,
  /** Apple 登录授权撤销失败 (error.auth.apple_token_revocation_failed) */
  APPLE_TOKEN_REVOCATION_FAILED: 11058,
  /** 该账号已绑定其他 Apple ID (error.auth.apple_already_bound) */
  APPLE_ALREADY_BOUND: 11060,
  /** 该账号已绑定其他微信 (error.auth.wechat_already_bound) */
  WECHAT_ALREADY_BOUND: 11061,
  /** 多租户切换功能未启用 (error.auth.tenant_switch_disabled) */
  TENANT_SWITCH_DISABLED: 11070,
  /** 切换租户必须提供当前有效访问令牌 (error.auth.tenant_switch_subject_token_required) */
  TENANT_SWITCH_SUBJECT_TOKEN_REQUIRED: 11071,
  /** 目标租户标识不能为空或格式非法 (error.auth.tenant_switch_tenant_id_required) */
  TENANT_SWITCH_TENANT_ID_REQUIRED: 11072,
  /** 无权切换至目标租户 (error.auth.tenant_switch_access_denied) */
  TENANT_SWITCH_ACCESS_DENIED: 11073,
  /** 数据已存在 (error.data.already_exists) */
  DATA_ALREADY_EXISTS: 12001,
  /** 数据不存在 (error.data.not_found) */
  DATA_NOT_FOUND: 12002,
  /** 数据格式错误 (error.data.invalid_format) */
  INVALID_DATA_FORMAT: 12003,
  /** 数据校验失败 (error.data.validation_failed) */
  DATA_VALIDATION_FAILED: 12004,
  /** 手机号格式不正确 (error.validation.phone_format) */
  INVALID_PHONE_FORMAT: 12005,
  /** 导出数据超出上限，请缩小筛选范围 (error.data.export_limit) */
  EXPORT_LIMIT_EXCEEDED: 12006,
  /** 操作失败 (error.operation.failed) */
  OPERATION_FAILED: 13001,
  /** 请勿重复操作 (error.operation.duplicate) */
  DUPLICATE_OPERATION: 13002,
  /** 当前状态不允许此操作 (error.operation.not_allowed) */
  OPERATION_NOT_ALLOWED: 13003,
  /** 存在关联数据，无法删除 (error.operation.dependent_data_exists) */
  DEPENDENT_DATA_EXISTS: 13004,
  /** 消息内容不能为空 (error.chat.message_required) */
  MESSAGE_REQUIRED: 13005,
  /** 接收者不能为空 (error.chat.recipient_required) */
  RECIPIENT_REQUIRED: 13006,
  /** 文件不存在 (error.file.not_found) */
  FILE_FILE_NOT_FOUND: 14001,
  /** 文件格式不支持 (error.file.unsupported_format) */
  UNSUPPORTED_FILE_FORMAT: 14002,
  /** 文件大小超过限制 (error.file.size_exceeded) */
  FILE_SIZE_EXCEEDED: 14003,
  /** 文件上传失败 (error.file.upload_error) */
  FILE_UPLOAD_ERROR: 14004,
  /** 文件删除失败 (error.file.delete_error) */
  FILE_DELETE_ERROR: 14005,
  /** 外部服务调用失败 (error.external.service_error) */
  EXTERNAL_SERVICE_ERROR: 15001,
  /** 外部服务调用超时 (error.external.service_timeout) */
  EXTERNAL_SERVICE_TIMEOUT: 15002,
  /** 外部服务调用失败 (error.external.service_detail) */
  EXTERNAL_SERVICE_DETAIL: 15003,
  /** 消息生产者初始化失败 (error.amqp.producer_init_failed) */
  PRODUCER_INIT_FAILED: 16001,
  /** 消息消费者初始化失败 (error.amqp.consumer_init_failed) */
  CONSUMER_INIT_FAILED: 16002,
  /** 消息发布失败 (error.amqp.publish_failed) */
  PUBLISH_FAILED: 16003,
  /** 租户 ID 格式非法 (error.tenant.id_invalid) */
  TENANT_ID_INVALID: 17001,
  /** 租户请求头与当前上下文不匹配 (error.tenant.header_mismatch) */
  TENANT_HEADER_MISMATCH: 17002,
  /** 缺少租户上下文 (error.tenant.context_missing) */
  TENANT_CONTEXT_MISSING: 17003,
  /** 部门不存在 (error.dept.not_found) */
  DEPT_NOT_FOUND: 20001,
  /** 角色不存在 (error.role.not_found) */
  ROLE_NOT_FOUND: 20002,
  /** 系统内置角色受保护 (error.role.system_protected) */
  ROLE_SYSTEM_PROTECTED: 20003,
  /** 字典不存在 (error.dict.not_found) */
  DICT_NOT_FOUND: 20004,
  /** 岗位不存在 (error.post.not_found) */
  POST_NOT_FOUND: 20005,
  /** 日志不存在 (error.log.not_found) */
  LOG_NOT_FOUND: 20006,
  /** 当前租户的角色编码已存在 (error.role.code_already_exists) */
  ROLE_CODE_EXISTS: 20007,
  /** 岗位编码已存在 (error.post.code_already_exists) */
  POST_CODE_EXISTS: 20008,
  /** 字典项不存在 (error.dict.item_not_found) */
  DICT_ITEM_NOT_FOUND: 20009,
  /** 字典类型无效 (error.dict.type_invalid) */
  DICT_TYPE_INVALID: 20010,
  /** 请先移除子字典项 (error.dict.item_has_children) */
  DICT_ITEM_HAS_CHILDREN: 20011,
  /** 角色仍被成员引用 (error.role.in_use) */
  ROLE_IN_USE: 20020,
  /** 消息不存在 (message.not_found) */
  MESSAGE_NOT_FOUND: 30501,
  /** 无权访问他人的消息 (message.forbidden) */
  MESSAGE_FORBIDDEN: 30502,
  /** 公告不存在 (announcement.not_found) */
  ANNOUNCEMENT_NOT_FOUND: 30551,
  /** 公告参数非法 (announcement.invalid) */
  ANNOUNCEMENT_INVALID: 30552,
  /** 公告已撤回 (announcement.revoked) */
  ANNOUNCEMENT_REVOKED: 30553,
  /** 定向公告须提供非空的角色标识 (announcement.role_required) */
  ROLE_REQUIRED: 30554,
  /** 暂不支持标签定向公告 (announcement.tag_unavailable) */
  TAG_UNAVAILABLE: 30555,
  /** 文件不存在 (error.file.not_found) */
  FILE_FILE_NOT_FOUND_40001: 40001,
  /** 文件为空 (error.file.empty) */
  FILE_EMPTY: 40002,
  /** 文件大小超过限制 (error.file.size_exceeded) */
  FILE_TOO_LARGE: 40003,
  /** 不支持的文件类型 (error.file.unsupported_format) */
  UNSUPPORTED_FILE_TYPE: 40004,
  /** 非法的文件名 (error.file.invalid_name) */
  INVALID_FILE_NAME: 40005,
  /** 文件上传失败 (error.file.upload_failed) */
  FILE_UPLOAD_FAILED: 40006,
  /** 文件下载失败 (error.file.download_failed) */
  FILE_DOWNLOAD_FAILED: 40007,
  /** 无权访问该文件 (error.file.access_denied) */
  FILE_ACCESS_DENIED: 40008,
  /** 上传键已绑定其他文件或已删除 (error.file.key_conflict) */
  KEY_CONFLICT: 40009,
  /** 文件自动恢复已耗尽，请联系管理员 (error.file.manual) */
  RECOVERY_EXHAUSTED: 40010,
  /** 租户存储配额不足 (error.file.quota) */
  STORAGE_QUOTA: 40011,
  /** 上传键格式无效 (error.file.invalid_key) */
  INVALID_KEY: 40012,
  /** 文件并发已达上限 (error.file.busy) */
  BUSY: 40013,
  /** 租户不存在 (error.tenant.not_found) */
  TENANT_NOT_FOUND: 41001,
  /** 租户已存在 (error.tenant.already_exists) */
  TENANT_ALREADY_EXISTS: 41002,
  /** 租户域名已存在 (error.tenant.domain_exists) */
  TENANT_DOMAIN_EXISTS: 41003,
  /** 租户已停用 (error.tenant.suspended) */
  TENANT_SUSPENDED: 41004,
  /** 租户已过期 (error.tenant.expired) */
  TENANT_EXPIRED: 41005,
  /** 默认租户受保护，不允许该操作 (error.tenant.default_protected) */
  DEFAULT_TENANT_PROTECTED: 41006,
  /** 租户成员不存在 (error.tenant.member_not_found) */
  TENANT_MEMBER_NOT_FOUND: 41007,
  /** 该账号已是租户成员 (error.tenant.member_already_exists) */
  TENANT_MEMBER_ALREADY_EXISTS: 41008,
  /** 租户成员已被禁用 (error.tenant.member_disabled) */
  TENANT_MEMBER_DISABLED: 41009,
  /** 租户至少保留一名活跃所有者 (error.tenant.last_owner_protected) */
  TENANT_LAST_OWNER_PROTECTED: 41010,
  /** 超出租户配额或角色数量限制 (error.tenant.member_limit_exceeded) */
  TENANT_MEMBER_LIMIT_EXCEEDED: 41011,
  /** 无权访问该租户 (error.tenant.access_denied) */
  TENANT_ACCESS_DENIED: 41012,
  /** 所分配角色不属于当前租户 (error.tenant.role_scope_mismatch) */
  TENANT_ROLE_SCOPE_MISMATCH: 41013,
  /** 不符合租户注销或恢复条件 (error.tenant.closure_denied) */
  TENANT_CLOSURE_DENIED: 41014,
  /** 邀请已失效或不可用 (error.tenant.invitation_unavailable) */
  INVITATION_UNAVAILABLE: 41015,
  /** 获取分布式锁失败 (error.lock.acquire_failed) */
  LOCK_ACQUIRE_FAILED: 90001,
  /** 获取分布式锁被中断 (error.lock.interrupted) */
  LOCK_INTERRUPTED: 90002,
  /** 分布式锁令牌初始化失败 (error.lock.token_init_failed) */
  LOCK_TOKEN_INIT_FAILED: 90003,
  /** 分布式锁释放失败 (error.lock.release_failed) */
  LOCK_RELEASE_FAILED: 90004,
} as const;

export type EagleErrorCodeKey = keyof typeof EAGLE_ERROR_CODE;
export type EagleErrorCodeValue = (typeof EAGLE_ERROR_CODE)[EagleErrorCodeKey];

export const EAGLE_ERROR_BY_CODE: Readonly<Record<number, EagleErrorCodeMeta>> = {
  400: {
    code: 400,
    name: "INVALID_PARAMETER",
    domain: "common",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.common.invalid_parameter",
    defaultMessage: "请求参数错误",
  },
  401: {
    code: 401,
    name: "UNAUTHORIZED",
    domain: "common",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.common.unauthorized",
    defaultMessage: "未授权，请先登录",
  },
  403: {
    code: 403,
    name: "FORBIDDEN",
    domain: "common",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.common.forbidden",
    defaultMessage: "无权限访问",
  },
  404: {
    code: 404,
    name: "NOT_FOUND",
    domain: "common",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.common.not_found",
    defaultMessage: "资源不存在",
  },
  405: {
    code: 405,
    name: "METHOD_NOT_ALLOWED",
    domain: "common",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.common.method_not_allowed",
    defaultMessage: "请求方法不支持",
  },
  409: {
    code: 409,
    name: "CONFLICT",
    domain: "common",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.common.conflict",
    defaultMessage: "请求冲突",
  },
  429: {
    code: 429,
    name: "TOO_MANY_REQUESTS",
    domain: "common",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.common.too_many_requests",
    defaultMessage: "请求过于频繁，请稍后再试",
  },
  500: {
    code: 500,
    name: "INTERNAL_SERVER_ERROR",
    domain: "server",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.server.internal_error",
    defaultMessage: "服务器内部错误",
  },
  503: {
    code: 503,
    name: "SERVICE_UNAVAILABLE",
    domain: "server",
    enumClass: "com.eagle.common.exception.codes.CommonErrorCode",
    messageKey: "error.server.service_unavailable",
    defaultMessage: "服务暂时不可用",
  },
  10001: {
    code: 10001,
    name: "USER_NOT_FOUND",
    domain: "user",
    enumClass: "com.eagle.system.userrole.domain.model.enums.UserErrorCode",
    messageKey: "error.user.not_found",
    defaultMessage: "用户不存在",
  },
  10007: {
    code: 10007,
    name: "USERNAME_REQUIRED",
    domain: "user",
    enumClass: "com.eagle.system.userrole.domain.model.enums.UserErrorCode",
    messageKey: "error.user.username_required",
    defaultMessage: "用户名不能为空",
  },
  10013: {
    code: 10013,
    name: "MAX_ROLES_EXCEEDED",
    domain: "user",
    enumClass: "com.eagle.system.userrole.domain.model.enums.UserErrorCode",
    messageKey: "error.user.max_roles_exceeded",
    defaultMessage: "用户最多分配 10 个角色",
  },
  10014: {
    code: 10014,
    name: "ADMIN_USER_PROTECTED",
    domain: "user",
    enumClass: "com.eagle.system.userrole.domain.model.enums.UserErrorCode",
    messageKey: "error.user.admin_protected",
    defaultMessage: "初始化管理员用户不允许执行该操作",
  },
  10015: {
    code: 10015,
    name: "ACCOUNT_ID_REQUIRED",
    domain: "user",
    enumClass: "com.eagle.system.userrole.domain.model.enums.UserErrorCode",
    messageKey: "error.user.account_id_required",
    defaultMessage: "账号 ID 不能为空",
  },
  11001: {
    code: 11001,
    name: "INVALID_TOKEN",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.invalid_token",
    defaultMessage: "Token无效",
  },
  11002: {
    code: 11002,
    name: "TOKEN_EXPIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.token_expired",
    defaultMessage: "Token已过期",
  },
  11003: {
    code: 11003,
    name: "INVALID_CAPTCHA",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.invalid_captcha",
    defaultMessage: "验证码错误",
  },
  11004: {
    code: 11004,
    name: "CAPTCHA_EXPIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.captcha_expired",
    defaultMessage: "验证码已过期",
  },
  11005: {
    code: 11005,
    name: "LOGIN_BLOCKED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.login_blocked",
    defaultMessage: "登录尝试过于频繁，请30分钟后重试",
  },
  11006: {
    code: 11006,
    name: "OPENID_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.openid_required",
    defaultMessage: "openid 不能为空",
  },
  11007: {
    code: 11007,
    name: "WEB_OPENID_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.web_openid_required",
    defaultMessage: "webOpenid 不能为空",
  },
  11008: {
    code: 11008,
    name: "MP_OPENID_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.mp_openid_required",
    defaultMessage: "mpOpenid 不能为空",
  },
  11009: {
    code: 11009,
    name: "WECHAT_CODE_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.wechat_code_required",
    defaultMessage: "微信登录 code 不能为空",
  },
  11010: {
    code: 11010,
    name: "SMS_PHONE_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.sms_phone_required",
    defaultMessage: "手机号不能为空",
  },
  11011: {
    code: 11011,
    name: "SMS_CODE_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.sms_code_required",
    defaultMessage: "验证码不能为空",
  },
  11012: {
    code: 11012,
    name: "SMS_RATE_LIMIT",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.sms_rate_limit",
    defaultMessage: "发送过于频繁，请60秒后重试",
  },
  11013: {
    code: 11013,
    name: "SMS_SEND_FAILED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.sms_send_failed",
    defaultMessage: "短信发送失败",
  },
  11014: {
    code: 11014,
    name: "WECHAT_LOGIN_FAILED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.wechat_login_failed",
    defaultMessage: "微信登录失败",
  },
  11015: {
    code: 11015,
    name: "WECHAT_USER_INFO_FAILED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.wechat_user_info_failed",
    defaultMessage: "获取微信用户信息失败",
  },
  11016: {
    code: 11016,
    name: "CLIENT_NOT_FOUND",
    domain: "client",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.client.not_found",
    defaultMessage: "客户端不存在",
  },
  11017: {
    code: 11017,
    name: "CLIENT_ID_EXISTS",
    domain: "client",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.client.already_exists",
    defaultMessage: "客户端 ID 已存在",
  },
  11018: {
    code: 11018,
    name: "CLIENT_ID_REQUIRED",
    domain: "client",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.client.id_required",
    defaultMessage: "客户端 ID 不能为空",
  },
  11019: {
    code: 11019,
    name: "CLIENT_NAME_REQUIRED",
    domain: "client",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.client.name_required",
    defaultMessage: "客户端名称不能为空",
  },
  11020: {
    code: 11020,
    name: "CLIENT_GRANT_TYPE_REQ",
    domain: "client",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.client.grant_type_required",
    defaultMessage: "授权类型不能为空",
  },
  11021: {
    code: 11021,
    name: "CLIENT_DISABLED",
    domain: "client",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.client.disabled",
    defaultMessage: "客户端已被禁用",
  },
  11022: {
    code: 11022,
    name: "ACCOUNT_NOT_FOUND",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.not_found",
    defaultMessage: "账号不存在",
  },
  11023: {
    code: 11023,
    name: "ACCOUNT_ALREADY_EXISTS",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.already_exists",
    defaultMessage: "账号已存在",
  },
  11024: {
    code: 11024,
    name: "ACCOUNT_LOCKED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.locked",
    defaultMessage: "账号已被锁定",
  },
  11025: {
    code: 11025,
    name: "ACCOUNT_NOT_LOCKED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.not_locked",
    defaultMessage: "账号未被锁定",
  },
  11026: {
    code: 11026,
    name: "PASSWORD_REQUIRED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.password_required",
    defaultMessage: "密码不能为空",
  },
  11027: {
    code: 11027,
    name: "NEW_PASSWORD_REQUIRED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.new_password_required",
    defaultMessage: "新密码不能为空",
  },
  11028: {
    code: 11028,
    name: "PHONE_REQUIRED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.phone_required",
    defaultMessage: "手机号不能为空",
  },
  11029: {
    code: 11029,
    name: "ACCOUNT_USERNAME_REQUIRED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.username_required",
    defaultMessage: "用户名不能为空",
  },
  11030: {
    code: 11030,
    name: "PHONE_NOT_BOUND",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.phone_not_bound",
    defaultMessage: "该手机号未绑定任何账号",
  },
  11031: {
    code: 11031,
    name: "PHONE_ALREADY_BOUND",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.phone_already_bound",
    defaultMessage: "该手机号已绑定其他账号",
  },
  11032: {
    code: 11032,
    name: "SMS_CODE_INVALID",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.sms_code_invalid",
    defaultMessage: "短信验证码错误或已过期",
  },
  11033: {
    code: 11033,
    name: "ACCOUNT_PHONE_ALREADY_SET",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.phone_already_set",
    defaultMessage: "该账号已绑定手机号",
  },
  11038: {
    code: 11038,
    name: "ACCOUNT_FROZEN",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.frozen",
    defaultMessage: "账号已被冻结：{0}",
  },
  11039: {
    code: 11039,
    name: "ACCOUNT_NOT_FROZEN",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.not_frozen",
    defaultMessage: "账号未被冻结",
  },
  11040: {
    code: 11040,
    name: "ACCOUNT_FREEZE_UNTIL_INVALID",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.freeze_until_invalid",
    defaultMessage: "冻结到期时间必须晚于当前时间",
  },
  11041: {
    code: 11041,
    name: "IDENTITY_BLACKLISTED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.identity_blacklisted",
    defaultMessage: "该身份已被禁止访问",
  },
  11042: {
    code: 11042,
    name: "IP_BLACKLISTED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.ip_blacklisted",
    defaultMessage: "当前 IP 已被禁止访问",
  },
  11043: {
    code: 11043,
    name: "BLACKLIST_DUPLICATE",
    domain: "blacklist",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.blacklist.duplicate",
    defaultMessage: "该黑名单条目已存在",
  },
  11044: {
    code: 11044,
    name: "BLACKLIST_NOT_FOUND",
    domain: "blacklist",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.blacklist.not_found",
    defaultMessage: "黑名单条目不存在",
  },
  11045: {
    code: 11045,
    name: "ADMIN_ACCOUNT_PROTECTED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.admin_protected",
    defaultMessage: "初始化管理员账号不允许执行该操作",
  },
  11050: {
    code: 11050,
    name: "PHONE_NOT_CHANGED",
    domain: "account",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.account.phone_not_changed",
    defaultMessage: "新手机号与当前手机号相同",
  },
  11051: {
    code: 11051,
    name: "APPLE_IDENTITY_TOKEN_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_identity_token_required",
    defaultMessage: "Apple identity token 不能为空",
  },
  11052: {
    code: 11052,
    name: "APPLE_NONCE_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_nonce_required",
    defaultMessage: "Apple nonce 不能为空",
  },
  11053: {
    code: 11053,
    name: "APPLE_IDENTITY_INVALID",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_identity_invalid",
    defaultMessage: "Apple 登录凭证无效",
  },
  11054: {
    code: 11054,
    name: "APPLE_SUBJECT_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_subject_required",
    defaultMessage: "Apple subject 不能为空",
  },
  11055: {
    code: 11055,
    name: "APPLE_AUTHORIZATION_CODE_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_authorization_code_required",
    defaultMessage: "Apple authorization code 不能为空",
  },
  11056: {
    code: 11056,
    name: "APPLE_NOT_CONFIGURED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_not_configured",
    defaultMessage: "Apple 登录服务尚未配置",
  },
  11057: {
    code: 11057,
    name: "APPLE_TOKEN_EXCHANGE_FAILED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_token_exchange_failed",
    defaultMessage: "Apple 授权码换票失败",
  },
  11058: {
    code: 11058,
    name: "APPLE_TOKEN_REVOCATION_FAILED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_token_revocation_failed",
    defaultMessage: "Apple 登录授权撤销失败",
  },
  11060: {
    code: 11060,
    name: "APPLE_ALREADY_BOUND",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.apple_already_bound",
    defaultMessage: "该账号已绑定其他 Apple ID",
  },
  11061: {
    code: 11061,
    name: "WECHAT_ALREADY_BOUND",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.wechat_already_bound",
    defaultMessage: "该账号已绑定其他微信",
  },
  11070: {
    code: 11070,
    name: "TENANT_SWITCH_DISABLED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.tenant_switch_disabled",
    defaultMessage: "多租户切换功能未启用",
  },
  11071: {
    code: 11071,
    name: "TENANT_SWITCH_SUBJECT_TOKEN_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.tenant_switch_subject_token_required",
    defaultMessage: "切换租户必须提供当前有效访问令牌",
  },
  11072: {
    code: 11072,
    name: "TENANT_SWITCH_TENANT_ID_REQUIRED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.tenant_switch_tenant_id_required",
    defaultMessage: "目标租户标识不能为空或格式非法",
  },
  11073: {
    code: 11073,
    name: "TENANT_SWITCH_ACCESS_DENIED",
    domain: "auth",
    enumClass: "com.eagle.auth.core.domain.AuthErrorCode",
    messageKey: "error.auth.tenant_switch_access_denied",
    defaultMessage: "无权切换至目标租户",
  },
  12001: {
    code: 12001,
    name: "DATA_ALREADY_EXISTS",
    domain: "data",
    enumClass: "com.eagle.common.exception.codes.DataErrorCode",
    messageKey: "error.data.already_exists",
    defaultMessage: "数据已存在",
  },
  12002: {
    code: 12002,
    name: "DATA_NOT_FOUND",
    domain: "data",
    enumClass: "com.eagle.common.exception.codes.DataErrorCode",
    messageKey: "error.data.not_found",
    defaultMessage: "数据不存在",
  },
  12003: {
    code: 12003,
    name: "INVALID_DATA_FORMAT",
    domain: "data",
    enumClass: "com.eagle.common.exception.codes.DataErrorCode",
    messageKey: "error.data.invalid_format",
    defaultMessage: "数据格式错误",
  },
  12004: {
    code: 12004,
    name: "DATA_VALIDATION_FAILED",
    domain: "data",
    enumClass: "com.eagle.common.exception.codes.DataErrorCode",
    messageKey: "error.data.validation_failed",
    defaultMessage: "数据校验失败",
  },
  12005: {
    code: 12005,
    name: "INVALID_PHONE_FORMAT",
    domain: "validation",
    enumClass: "com.eagle.common.exception.codes.DataErrorCode",
    messageKey: "error.validation.phone_format",
    defaultMessage: "手机号格式不正确",
  },
  12006: {
    code: 12006,
    name: "EXPORT_LIMIT_EXCEEDED",
    domain: "data",
    enumClass: "com.eagle.common.exception.codes.DataErrorCode",
    messageKey: "error.data.export_limit",
    defaultMessage: "导出数据超出上限，请缩小筛选范围",
  },
  13001: {
    code: 13001,
    name: "OPERATION_FAILED",
    domain: "operation",
    enumClass: "com.eagle.common.exception.codes.OperationErrorCode",
    messageKey: "error.operation.failed",
    defaultMessage: "操作失败",
  },
  13002: {
    code: 13002,
    name: "DUPLICATE_OPERATION",
    domain: "operation",
    enumClass: "com.eagle.common.exception.codes.OperationErrorCode",
    messageKey: "error.operation.duplicate",
    defaultMessage: "请勿重复操作",
  },
  13003: {
    code: 13003,
    name: "OPERATION_NOT_ALLOWED",
    domain: "operation",
    enumClass: "com.eagle.common.exception.codes.OperationErrorCode",
    messageKey: "error.operation.not_allowed",
    defaultMessage: "当前状态不允许此操作",
  },
  13004: {
    code: 13004,
    name: "DEPENDENT_DATA_EXISTS",
    domain: "operation",
    enumClass: "com.eagle.common.exception.codes.OperationErrorCode",
    messageKey: "error.operation.dependent_data_exists",
    defaultMessage: "存在关联数据，无法删除",
  },
  13005: {
    code: 13005,
    name: "MESSAGE_REQUIRED",
    domain: "chat",
    enumClass: "com.eagle.common.exception.codes.OperationErrorCode",
    messageKey: "error.chat.message_required",
    defaultMessage: "消息内容不能为空",
  },
  13006: {
    code: 13006,
    name: "RECIPIENT_REQUIRED",
    domain: "chat",
    enumClass: "com.eagle.common.exception.codes.OperationErrorCode",
    messageKey: "error.chat.recipient_required",
    defaultMessage: "接收者不能为空",
  },
  14001: {
    code: 14001,
    name: "FILE_NOT_FOUND",
    domain: "file",
    enumClass: "com.eagle.common.exception.codes.FileErrorCode",
    messageKey: "error.file.not_found",
    defaultMessage: "文件不存在",
  },
  14002: {
    code: 14002,
    name: "UNSUPPORTED_FILE_FORMAT",
    domain: "file",
    enumClass: "com.eagle.common.exception.codes.FileErrorCode",
    messageKey: "error.file.unsupported_format",
    defaultMessage: "文件格式不支持",
  },
  14003: {
    code: 14003,
    name: "FILE_SIZE_EXCEEDED",
    domain: "file",
    enumClass: "com.eagle.common.exception.codes.FileErrorCode",
    messageKey: "error.file.size_exceeded",
    defaultMessage: "文件大小超过限制",
  },
  14004: {
    code: 14004,
    name: "FILE_UPLOAD_ERROR",
    domain: "file",
    enumClass: "com.eagle.common.exception.codes.FileErrorCode",
    messageKey: "error.file.upload_error",
    defaultMessage: "文件上传失败",
  },
  14005: {
    code: 14005,
    name: "FILE_DELETE_ERROR",
    domain: "file",
    enumClass: "com.eagle.common.exception.codes.FileErrorCode",
    messageKey: "error.file.delete_error",
    defaultMessage: "文件删除失败",
  },
  15001: {
    code: 15001,
    name: "EXTERNAL_SERVICE_ERROR",
    domain: "external",
    enumClass: "com.eagle.common.exception.codes.ExternalErrorCode",
    messageKey: "error.external.service_error",
    defaultMessage: "外部服务调用失败",
  },
  15002: {
    code: 15002,
    name: "EXTERNAL_SERVICE_TIMEOUT",
    domain: "external",
    enumClass: "com.eagle.common.exception.codes.ExternalErrorCode",
    messageKey: "error.external.service_timeout",
    defaultMessage: "外部服务调用超时",
  },
  15003: {
    code: 15003,
    name: "EXTERNAL_SERVICE_DETAIL",
    domain: "external",
    enumClass: "com.eagle.common.exception.codes.ExternalErrorCode",
    messageKey: "error.external.service_detail",
    defaultMessage: "外部服务调用失败",
  },
  16001: {
    code: 16001,
    name: "PRODUCER_INIT_FAILED",
    domain: "amqp",
    enumClass: "com.eagle.amqp.exception.AmqpErrorCode",
    messageKey: "error.amqp.producer_init_failed",
    defaultMessage: "消息生产者初始化失败",
  },
  16002: {
    code: 16002,
    name: "CONSUMER_INIT_FAILED",
    domain: "amqp",
    enumClass: "com.eagle.amqp.exception.AmqpErrorCode",
    messageKey: "error.amqp.consumer_init_failed",
    defaultMessage: "消息消费者初始化失败",
  },
  16003: {
    code: 16003,
    name: "PUBLISH_FAILED",
    domain: "amqp",
    enumClass: "com.eagle.amqp.exception.AmqpErrorCode",
    messageKey: "error.amqp.publish_failed",
    defaultMessage: "消息发布失败",
  },
  17001: {
    code: 17001,
    name: "TENANT_ID_INVALID",
    domain: "tenant",
    enumClass: "com.eagle.common.tenant.TenantContextErrorCode",
    messageKey: "error.tenant.id_invalid",
    defaultMessage: "租户 ID 格式非法",
  },
  17002: {
    code: 17002,
    name: "TENANT_HEADER_MISMATCH",
    domain: "tenant",
    enumClass: "com.eagle.common.tenant.TenantContextErrorCode",
    messageKey: "error.tenant.header_mismatch",
    defaultMessage: "租户请求头与当前上下文不匹配",
  },
  17003: {
    code: 17003,
    name: "TENANT_CONTEXT_MISSING",
    domain: "tenant",
    enumClass: "com.eagle.common.tenant.TenantContextErrorCode",
    messageKey: "error.tenant.context_missing",
    defaultMessage: "缺少租户上下文",
  },
  20001: {
    code: 20001,
    name: "DEPT_NOT_FOUND",
    domain: "dept",
    enumClass: "com.eagle.system.userrole.domain.model.enums.SystemErrorCode",
    messageKey: "error.dept.not_found",
    defaultMessage: "部门不存在",
  },
  20002: {
    code: 20002,
    name: "ROLE_NOT_FOUND",
    domain: "role",
    enumClass: "com.eagle.system.userrole.domain.model.enums.SystemErrorCode",
    messageKey: "error.role.not_found",
    defaultMessage: "角色不存在",
  },
  20003: {
    code: 20003,
    name: "ROLE_SYSTEM_PROTECTED",
    domain: "role",
    enumClass: "com.eagle.system.userrole.domain.model.enums.SystemErrorCode",
    messageKey: "error.role.system_protected",
    defaultMessage: "系统内置角色受保护",
  },
  20004: {
    code: 20004,
    name: "DICT_NOT_FOUND",
    domain: "dict",
    enumClass: "com.eagle.system.dictionary.domain.model.enums.DictErrorCode",
    messageKey: "error.dict.not_found",
    defaultMessage: "字典不存在",
  },
  20005: {
    code: 20005,
    name: "POST_NOT_FOUND",
    domain: "post",
    enumClass: "com.eagle.system.userrole.domain.model.enums.SystemErrorCode",
    messageKey: "error.post.not_found",
    defaultMessage: "岗位不存在",
  },
  20006: {
    code: 20006,
    name: "LOG_NOT_FOUND",
    domain: "log",
    enumClass: "com.eagle.system.log.domain.model.enums.LogErrorCode",
    messageKey: "error.log.not_found",
    defaultMessage: "日志不存在",
  },
  20007: {
    code: 20007,
    name: "ROLE_CODE_EXISTS",
    domain: "role",
    enumClass: "com.eagle.system.userrole.domain.model.enums.SystemErrorCode",
    messageKey: "error.role.code_already_exists",
    defaultMessage: "当前租户的角色编码已存在",
  },
  20008: {
    code: 20008,
    name: "POST_CODE_EXISTS",
    domain: "post",
    enumClass: "com.eagle.system.userrole.domain.model.enums.SystemErrorCode",
    messageKey: "error.post.code_already_exists",
    defaultMessage: "岗位编码已存在",
  },
  20009: {
    code: 20009,
    name: "DICT_ITEM_NOT_FOUND",
    domain: "dict",
    enumClass: "com.eagle.system.dictionary.domain.model.enums.DictErrorCode",
    messageKey: "error.dict.item_not_found",
    defaultMessage: "字典项不存在",
  },
  20010: {
    code: 20010,
    name: "DICT_TYPE_INVALID",
    domain: "dict",
    enumClass: "com.eagle.system.dictionary.domain.model.enums.DictErrorCode",
    messageKey: "error.dict.type_invalid",
    defaultMessage: "字典类型无效",
  },
  20011: {
    code: 20011,
    name: "DICT_ITEM_HAS_CHILDREN",
    domain: "dict",
    enumClass: "com.eagle.system.dictionary.domain.model.enums.DictErrorCode",
    messageKey: "error.dict.item_has_children",
    defaultMessage: "请先移除子字典项",
  },
  20020: {
    code: 20020,
    name: "ROLE_IN_USE",
    domain: "role",
    enumClass: "com.eagle.system.userrole.domain.model.enums.SystemErrorCode",
    messageKey: "error.role.in_use",
    defaultMessage: "角色仍被成员引用",
  },
  30501: {
    code: 30501,
    name: "MESSAGE_NOT_FOUND",
    domain: "message",
    enumClass: "com.eagle.system.message.domain.model.MessageErrorCode",
    messageKey: "message.not_found",
    defaultMessage: "消息不存在",
  },
  30502: {
    code: 30502,
    name: "MESSAGE_FORBIDDEN",
    domain: "message",
    enumClass: "com.eagle.system.message.domain.model.MessageErrorCode",
    messageKey: "message.forbidden",
    defaultMessage: "无权访问他人的消息",
  },
  30551: {
    code: 30551,
    name: "ANNOUNCEMENT_NOT_FOUND",
    domain: "announcement",
    enumClass: "com.eagle.system.message.announcement.domain.model.AnnouncementErrorCode",
    messageKey: "announcement.not_found",
    defaultMessage: "公告不存在",
  },
  30552: {
    code: 30552,
    name: "ANNOUNCEMENT_INVALID",
    domain: "announcement",
    enumClass: "com.eagle.system.message.announcement.domain.model.AnnouncementErrorCode",
    messageKey: "announcement.invalid",
    defaultMessage: "公告参数非法",
  },
  30553: {
    code: 30553,
    name: "ANNOUNCEMENT_REVOKED",
    domain: "announcement",
    enumClass: "com.eagle.system.message.announcement.domain.model.AnnouncementErrorCode",
    messageKey: "announcement.revoked",
    defaultMessage: "公告已撤回",
  },
  30554: {
    code: 30554,
    name: "ROLE_REQUIRED",
    domain: "announcement",
    enumClass: "com.eagle.system.message.announcement.domain.model.AnnouncementErrorCode",
    messageKey: "announcement.role_required",
    defaultMessage: "定向公告须提供非空的角色标识",
  },
  30555: {
    code: 30555,
    name: "TAG_UNAVAILABLE",
    domain: "announcement",
    enumClass: "com.eagle.system.message.announcement.domain.model.AnnouncementErrorCode",
    messageKey: "announcement.tag_unavailable",
    defaultMessage: "暂不支持标签定向公告",
  },
  40001: {
    code: 40001,
    name: "FILE_NOT_FOUND",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.not_found",
    defaultMessage: "文件不存在",
  },
  40002: {
    code: 40002,
    name: "FILE_EMPTY",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.empty",
    defaultMessage: "文件为空",
  },
  40003: {
    code: 40003,
    name: "FILE_TOO_LARGE",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.size_exceeded",
    defaultMessage: "文件大小超过限制",
  },
  40004: {
    code: 40004,
    name: "UNSUPPORTED_FILE_TYPE",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.unsupported_format",
    defaultMessage: "不支持的文件类型",
  },
  40005: {
    code: 40005,
    name: "INVALID_FILE_NAME",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.invalid_name",
    defaultMessage: "非法的文件名",
  },
  40006: {
    code: 40006,
    name: "FILE_UPLOAD_FAILED",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.upload_failed",
    defaultMessage: "文件上传失败",
  },
  40007: {
    code: 40007,
    name: "FILE_DOWNLOAD_FAILED",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.download_failed",
    defaultMessage: "文件下载失败",
  },
  40008: {
    code: 40008,
    name: "FILE_ACCESS_DENIED",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.access_denied",
    defaultMessage: "无权访问该文件",
  },
  40009: {
    code: 40009,
    name: "KEY_CONFLICT",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.key_conflict",
    defaultMessage: "上传键已绑定其他文件或已删除",
  },
  40010: {
    code: 40010,
    name: "RECOVERY_EXHAUSTED",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.manual",
    defaultMessage: "文件自动恢复已耗尽，请联系管理员",
  },
  40011: {
    code: 40011,
    name: "STORAGE_QUOTA",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.quota",
    defaultMessage: "租户存储配额不足",
  },
  40012: {
    code: 40012,
    name: "INVALID_KEY",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.invalid_key",
    defaultMessage: "上传键格式无效",
  },
  40013: {
    code: 40013,
    name: "BUSY",
    domain: "file",
    enumClass: "com.eagle.system.file.domain.model.enums.FileErrorCode",
    messageKey: "error.file.busy",
    defaultMessage: "文件并发已达上限",
  },
  41001: {
    code: 41001,
    name: "TENANT_NOT_FOUND",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.not_found",
    defaultMessage: "租户不存在",
  },
  41002: {
    code: 41002,
    name: "TENANT_ALREADY_EXISTS",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.already_exists",
    defaultMessage: "租户已存在",
  },
  41003: {
    code: 41003,
    name: "TENANT_DOMAIN_EXISTS",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.domain_exists",
    defaultMessage: "租户域名已存在",
  },
  41004: {
    code: 41004,
    name: "TENANT_SUSPENDED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.suspended",
    defaultMessage: "租户已停用",
  },
  41005: {
    code: 41005,
    name: "TENANT_EXPIRED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.expired",
    defaultMessage: "租户已过期",
  },
  41006: {
    code: 41006,
    name: "DEFAULT_TENANT_PROTECTED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.default_protected",
    defaultMessage: "默认租户受保护，不允许该操作",
  },
  41007: {
    code: 41007,
    name: "TENANT_MEMBER_NOT_FOUND",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.member_not_found",
    defaultMessage: "租户成员不存在",
  },
  41008: {
    code: 41008,
    name: "TENANT_MEMBER_ALREADY_EXISTS",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.member_already_exists",
    defaultMessage: "该账号已是租户成员",
  },
  41009: {
    code: 41009,
    name: "TENANT_MEMBER_DISABLED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.member_disabled",
    defaultMessage: "租户成员已被禁用",
  },
  41010: {
    code: 41010,
    name: "TENANT_LAST_OWNER_PROTECTED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.last_owner_protected",
    defaultMessage: "租户至少保留一名活跃所有者",
  },
  41011: {
    code: 41011,
    name: "TENANT_MEMBER_LIMIT_EXCEEDED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.member_limit_exceeded",
    defaultMessage: "超出租户配额或角色数量限制",
  },
  41012: {
    code: 41012,
    name: "TENANT_ACCESS_DENIED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.access_denied",
    defaultMessage: "无权访问该租户",
  },
  41013: {
    code: 41013,
    name: "TENANT_ROLE_SCOPE_MISMATCH",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.role_scope_mismatch",
    defaultMessage: "所分配角色不属于当前租户",
  },
  41014: {
    code: 41014,
    name: "TENANT_CLOSURE_DENIED",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.closure_denied",
    defaultMessage: "不符合租户注销或恢复条件",
  },
  41015: {
    code: 41015,
    name: "INVITATION_UNAVAILABLE",
    domain: "tenant",
    enumClass: "com.eagle.system.tenant.domain.model.enums.TenantErrorCode",
    messageKey: "error.tenant.invitation_unavailable",
    defaultMessage: "邀请已失效或不可用",
  },
  90001: {
    code: 90001,
    name: "LOCK_ACQUIRE_FAILED",
    domain: "lock",
    enumClass: "com.eagle.common.exception.codes.LockErrorCode",
    messageKey: "error.lock.acquire_failed",
    defaultMessage: "获取分布式锁失败",
  },
  90002: {
    code: 90002,
    name: "LOCK_INTERRUPTED",
    domain: "lock",
    enumClass: "com.eagle.common.exception.codes.LockErrorCode",
    messageKey: "error.lock.interrupted",
    defaultMessage: "获取分布式锁被中断",
  },
  90003: {
    code: 90003,
    name: "LOCK_TOKEN_INIT_FAILED",
    domain: "lock",
    enumClass: "com.eagle.common.exception.codes.LockErrorCode",
    messageKey: "error.lock.token_init_failed",
    defaultMessage: "分布式锁令牌初始化失败",
  },
  90004: {
    code: 90004,
    name: "LOCK_RELEASE_FAILED",
    domain: "lock",
    enumClass: "com.eagle.common.exception.codes.LockErrorCode",
    messageKey: "error.lock.release_failed",
    defaultMessage: "分布式锁释放失败",
  },
};

export function findEagleErrorMeta(code: number | undefined): EagleErrorCodeMeta | undefined {
  if (code === undefined) {
    return undefined;
  }
  return EAGLE_ERROR_BY_CODE[code];
}
