# `eagle-cloud` 整仓独立项目模板导出设计

> 日期：2026-12-08  
> 状态：已确认

## 1. 目标与边界

- **目标**：保持 `eagle-cloud` 作为可编译、可测试、可演进的真源仓库，通过一条 Gradle 命令干净导出为**完全独立、零 `eagle` 残留**的新项目仓库，并在导出仓内直接通过 `build-logic` 测试、`verifyServiceTemplate`、Checkstyle、NullAway、ArchUnit/Modulith 与单元测试。
- **非目标**：
  - 不将主仓源码替换为 `{{placeholder}}` 占位符模板；
  - 不提供导出后新项目向模板仓增量回拉上游更新的合并工具；
  - 不在本次范围内置云端 GitHub Actions 初始化工作流（后续可在本地导出引擎之上薄封装）。
- **防失败底线（Anti-goals）**：
  - 不将 `.git`、`.gradle`、`build/`、`gradle.properties`、`.env` 等本地脏文件/敏感文件带入新仓；
  - 不损坏 `.jar`、`.p12`、`.jks`、`.ico` 等二进制文件；
  - 不遗漏 `banner.txt` 的 Unicode 艺术字、Checkstyle 路径正则、`AutoConfiguration.imports`、Gradle 插件文件名或 JaCoCo 模块基线台账；
  - 导出后的新仓中 `build-logic` 自带单元测试必须继续全部通过。

## 2. 方案对比与决策

| 方案 | 优点 | 缺点/取舍 | 结论 |
| --- | --- | --- | --- |
| **1. 仓内 Gradle 导出引擎 + 防腐化回归任务** | 主仓 100% 健康；零外部工具依赖；Java 编写可复用 JUnit 测试；可精确控制多级包路径与特殊文件 | 导出后新仓独立演进，不反向同步上游模板 | **采用** |
| 2. GitHub Template + Actions 自动初始化 | 浏览器点选即可生成新仓 | 强绑定 GitHub，且底层仍需方案一的转换引擎 | 后续可作为外壳叠加 |
| 3. Copier 模板分支 | 支持 `copier update` 增量同步 | 需维护双分支与额外 CLI 工具；大面积重命名后跨版本三方合并冲突重 | 放弃 |

### 默认工程决策

1. **`brand` 限定为小写字母数字单段（`^[a-z][a-z0-9]{1,20}$`）**：在仓库中同时用于模块名（`eagle-bom`）、YAML 前缀（`eagle.*`）、SQL 库/表前缀（`eagle_auth`/`eagle_audit_log`）和 Gradle DSL 扩展（`eagleCoverage`）。产品名包含空格或连字符时通过 `--repo-name` 和 `--display-name` 表达。
2. **只导出到新目录，不提供 `--in-place` 原地改名**：保证工作区安全边界；配合 `--init-git` 导出后可直接初始化新 Git 仓库。
3. **开发态 `jwt-keystore.p12` 保留原样拷贝**：保障导出仓开箱即可跑通本地启动和全部测试，同时在导出日志中提示生产前替换独立密钥库。
4. **`verifyProjectTemplate` 作为独立按需验证任务**：避免每次 PR 默认 CI 耗时翻倍，可在改造模板或关键基础架构时显式运行验证。

## 3. CLI 接口与参数推导

注册于根工程（`build-logic/scaffold/src/main/groovy/eagle.scaffold-conventions.gradle`）：

- `./gradlew exportProjectTemplate`（支持 `--flag` 与 `-Pkey=value` 双写法）
- `./gradlew verifyProjectTemplate`

| 参数 | 必填 | 默认推导（以 `--brand=nova` 为例） | 校验约束 |
| --- | --- | --- | --- |
| `--brand` / `-Pbrand` | 是 | 无 | `^[a-z][a-z0-9]{1,20}$`，不得与源标识相同，且目标各派生字段不得包含源 `brand` 子串 |
| `--target` / `-Ptarget` / `-PtargetDir` | 是 | 无 | 不得指向当前仓库目录自身或其祖先；不得指向 `build/` 之外的当前仓库子目录；非空目录需显式 `--force` |
| `--group` / `-Pgroup` | 否 | `com.<brand>` | 至少两段合法 Java 包名 `^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$` |
| `--repo-name` / `-PrepoName` | 否 | `<brand>-cloud` | `^[a-z][a-z0-9-]{1,40}$` |
| `--display-name` / `-PdisplayName` | 否 | `<Pascal> Cloud` | 非空 |
| `--domain` / `-Pdomain` | 否 | `<brand>.com` | 合法域名 `^[a-z0-9-]+(\.[a-z0-9-]+)+$` |
| `--init-git` / `-PinitGit` | 否 | `false` | 导出并审计通过后执行 `git init` |
| `--force` / `-Pforce` | 否 | `false` | 允许清空并覆盖非空目标目录 |

## 4. 转换引擎架构

核心实现位于 `build-logic/scaffold/src/main/java/com/eagle/build/template/`：

1. **干净文件采集**：优先调用 `git -c core.quotepath=false -C <repoRoot> ls-files -z` 获取全部 Git 跟踪文件，正确处理含中文路径的文件并天然隔离 `.git`、`.gradle`、`build/`、`gradle.properties`、`.env`；当无 `.git` 元数据（如隔离单测临时目录）时按显式安全过滤规则遍历目录。
2. **路径有序重写**：
   1. Gradle 对外插件文件名：`com.eagle.<x>.gradle` → `<group>.<x>.gradle`；
   2. 包目录路径段：按路径段边界匹配 `com/eagle` → `<groupPath>`（支持多级包名如 `io/acme/nova`）；
   3. 仓库名路径段：`eagle-cloud` → `<repoName>`；
   4. 大驼峰类名/文件名：`Eagle` → `<Pascal>`；
   5. 小写目录/文件名：`eagle` → `<brand>`；
   6. 全大写片段：`EAGLE` → `<UPPER>`。
3. **二进制保护与 `banner.txt` 重绘**：按扩展名及 NUL 字节检测跳过二进制文件并按字节拷贝；针对 `banner.txt` 直接生成基于目标 `upperBrand` / `displayName` 的干净 Spring Boot 启动横幅，消除硬编码 Unicode 块状 `EAGLE` 艺术字。
4. **文本内容分层精确替换**（由具体到通用，防止误伤）：
   `checkstylePathRegex`（`[\\/]com[\\/]eagle[\\/]`）→ Java 双反斜杠正则（`com\\.eagle`）→ 单反斜杠正则（`com\.eagle`）→ `com.eagle` → `com/eagle` → `eagle-cloud` → `Eagle Cloud` → `eagle.com` / `eagle.cloud` → `EAGLE` → `Eagle` → `eagle`。
5. **权限保留与零残留审计**：保持 `gradlew` 等文件的可执行权限；导出完成后扫描目标目录全部相对路径与文本文件内容，确保大小写不敏感匹配源 `brand` 为零命中，否则立即报错并打印命中行清单。
6. **自举与双端可测试性**：`TemplateIdentity.currentRepo()` 自身随仓导出同步替换，使导出仓具备二次导出能力；`build-logic` 单元测试使用虚构标识（`phoenix` → `aurora`），不硬编码 `eagle` 字面量，保证新仓内 `./gradlew -p build-logic test` 依然全绿。
7. **防腐化回归任务 `verifyProjectTemplate`**：将真实仓库导出为多级包名测试项目（`acme` / `io.example.acme` / `acme-cloud` / `acme.io`），自动通过零残留审计后，在导出目录内依次执行 `./gradlew -p build-logic test`、`./gradlew verifyServiceTemplate` 与 `./gradlew checkstyleMain test`。
