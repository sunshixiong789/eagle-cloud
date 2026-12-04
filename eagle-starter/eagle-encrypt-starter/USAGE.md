# eagle-encrypt-starter — JPA 字段级加密（AES-256）

## 何时使用

- 数据库需要静态加密存储手机号、身份证号、银行卡号、联系地址等个人敏感信息
- 希望在 JPA 实体读写时通过 `@Convert` 对业务代码透明地完成加解密

## 何时不要使用

- 登录密码 → 使用单向密码哈希（如 BCrypt / `PasswordEncoder`），不要用可逆加密
- 需要直接按明文范围查询或模糊检索的列 → 随机 IV 每次密文不同，无法直接命中索引或 `LIKE`
- 需要整库透明加密 → 使用数据库层面 TDE

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-encrypt-starter')
```

> `jakarta.persistence-api` 在本 starter 中为 `compileOnly`，运行时由 `eagle-data-jpa-starter` 提供。

```yaml
eagle:
  encrypt:
    secret-key: ${EAGLE_ENCRYPT_SECRET_KEY}   # 必须通过环境变量 / Secret 注入
    # 多版本密钥轮换时改用：
    # active-key-id: v2
    # keys:
    #   v1: ${EAGLE_ENCRYPT_KEY_V1:}
    #   v2: ${EAGLE_ENCRYPT_KEY_V2}
    # 开发环境如需无密钥透明透传，必须显式开启：allow-plaintext-fallback: true
```

- **Fail-Fast 防护**：当 `eagle.encrypt.secret-key` 与 `eagle.encrypt.keys` 均未配置或为空白时，`EncryptionService` Bean 不注册，`EncryptedStringConverter` **默认拒绝静默明文落库并抛出异常**（仅当显式配置 `eagle.encrypt.allow-plaintext-fallback=true` 时才原样透传）。
- **加密算法**：`AesEncryptionService` 使用 `AES/GCM/NoPadding`（128-bit 认证标签），将密钥经 `SHA-256` 派生为 32 字节 AES-256 密钥，每次加密生成 12 字节随机 IV（复用线程安全 `SecureRandom`），输出格式为 `enc:gcm:<keyId>:<Base64(IV + CipherText + AuthTag)>`，同时兼容解密历史 `AES/CBC/PKCS5Padding` 密文。

## 核心 API

| 类 / 接口 | 用途 |
|---|---|
| `EncryptedStringConverter` | JPA `AttributeConverter<String, String>`；未配密钥时默认抛异常阻断明文落库，显式开启 `allow-plaintext-fallback=true` 时原样透传 |
| `EncryptionService` | 加解密接口：`String encrypt(String plaintext)` / `String decrypt(String ciphertext)` |
| `AesEncryptionService` | `EncryptionService` 默认实现，基于 `AES/GCM/NoPadding` + 多版本密钥环 + 历史 CBC 兼容 |
| `EncryptProperties` | 配置属性类，前缀 `eagle.encrypt` |

## 最小示例

```java
// 1) 在 JPA 实体敏感字段上标注 @Convert
@Entity
@Table(name = "customer")
@Getter
@NoArgsConstructor
public class Customer extends BaseAggregateRoot<Customer> {

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "mobile", length = 256, comment = "手机号（AES 加密存储）")
    private String mobile;

    // 如需按手机号等值查询，另建不可逆哈希列用于索引检索
    @Column(name = "mobile_hash", length = 64, comment = "手机号 SHA-256 哈希（用于等值查询）")
    private String mobileHash;
}

// 2) 非 JPA 场景也可直接注入 EncryptionService（配置密钥后可用）
@Service
public class SensitiveFieldHelper {

    private final ObjectProvider<EncryptionService> encryptionServiceProvider;

    public SensitiveFieldHelper(ObjectProvider<EncryptionService> encryptionServiceProvider) {
        this.encryptionServiceProvider = encryptionServiceProvider;
    }

    public String encryptIfEnabled(String raw) {
        EncryptionService service = encryptionServiceProvider.getIfAvailable();
        return service != null ? service.encrypt(raw) : raw;
    }
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.encrypt.secret-key` | String | `null` | 单密钥模式密钥原值（经 SHA-256 派生为 32 字节密钥） |
| `eagle.encrypt.active-key-id` | String | `"v1"` | 当前写入使用的密钥版本 ID |
| `eagle.encrypt.keys` | Map\<String, String\> | `{}` | 多版本密钥环（`keyId -> secret`），支持平滑轮换 |
| `eagle.encrypt.allow-plaintext-fallback` | boolean | `false` | 无密钥时是否允许 `EncryptedStringConverter` 明文透传 |

## 常见错误

- ❌ 对加密列直接写 `WHERE mobile = ?` → ✅ 因每次生成随机 IV，相同明文密文不同，需配合独立哈希列（如 `mobile_hash`）做等值查询
- ❌ 将明文密钥写死在 `application.yml` 或代码中 → ✅ 必须通过环境变量 `EAGLE_ENCRYPT_SECRET_KEY` / 容器 Secret / Consul KV 注入
- ❌ 数据库字段 `VARCHAR` 长度按明文预留（如 `VARCHAR(11)`）→ ✅ Base64(16B IV + 密文) 明显长于明文，需预留足够长度（如 `VARCHAR(256)`）
- ❌ 未配置密钥时直接强依赖注入 `EncryptionService` → ✅ 未配置密钥时该 Bean 不会注册，应按需使用 `ObjectProvider<EncryptionService>` 或确保环境配置非空密钥

## 关联规则

- `.agents/rules/05-security.md` — 敏感字段加密与密钥管理规范
- `.agents/rules/04-data.md` — JPA 实体字段与索引规范
- `.agents/rules/00-core.md` — 配置与凭据安全基线
