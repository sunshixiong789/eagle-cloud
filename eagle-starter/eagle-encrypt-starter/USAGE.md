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
    secret-key: ${EAGLE_ENCRYPT_SECRET_KEY:}   # 必须通过环境变量 / Secret 注入；留空则进入透明模式
```

- **透明模式**：当 `eagle.encrypt.secret-key` 未配置或为空白字符串时，`EncryptionService` Bean **不会注册**，仅注册 `EncryptedStringConverter`，此时读写均原样透传字符串，便于开发测试与渐进式迁移。
- **加密算法**：`AesEncryptionService` 使用 `AES/CBC/PKCS5Padding`，将 `secret-key` 经 `SHA-256` 派生为 32 字节（256 位）AES 密钥，每次加密生成 16 字节随机 IV（`SecureRandom`），输出格式为 `Base64(IV[16 bytes] + CipherText)`。

## 核心 API

| 类 / 接口 | 用途 |
|---|---|
| `EncryptedStringConverter` | JPA `AttributeConverter<String, String>`；通过 `@Autowired(required = false)` 注入 `EncryptionService`，服务缺失或值为 `null` 时原样返回 |
| `EncryptionService` | 加解密接口：`String encrypt(String plaintext)` / `String decrypt(String ciphertext)`（入参为 `null` 时返回 `null`） |
| `AesEncryptionService` | `EncryptionService` 默认实现，基于 `AES/CBC/PKCS5Padding` + `SHA-256` 密钥派生 + 随机 IV |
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
| `eagle.encrypt.secret-key` | String | `null` | 加密密钥原值（经 SHA-256 派生为 32 字节密钥）；未配置或为空白时不启用 `EncryptionService`，转换器以透明模式运行 |

## 常见错误

- ❌ 对加密列直接写 `WHERE mobile = ?` → ✅ 因每次生成随机 IV，相同明文密文不同，需配合独立哈希列（如 `mobile_hash`）做等值查询
- ❌ 将明文密钥写死在 `application.yml` 或代码中 → ✅ 必须通过环境变量 `EAGLE_ENCRYPT_SECRET_KEY` / 容器 Secret / Consul KV 注入
- ❌ 数据库字段 `VARCHAR` 长度按明文预留（如 `VARCHAR(11)`）→ ✅ Base64(16B IV + 密文) 明显长于明文，需预留足够长度（如 `VARCHAR(256)`）
- ❌ 未配置密钥时直接强依赖注入 `EncryptionService` → ✅ 未配置密钥时该 Bean 不会注册，应按需使用 `ObjectProvider<EncryptionService>` 或确保环境配置非空密钥

## 关联规则

- `.agents/rules/05-security.md` — 敏感字段加密与密钥管理规范
- `.agents/rules/04-data.md` — JPA 实体字段与索引规范
- `.agents/rules/00-core.md` — 配置与凭据安全基线
