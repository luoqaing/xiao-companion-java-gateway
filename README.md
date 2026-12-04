# 晓教育伴学助手 · Java 会话协调模块

使用 **Spring Boot、MyBatis-Plus、Redisson** 实现的独立内网会话模块。它保存学生会话的活跃生成状态，并通过 Redisson 会话锁与数据库版本条件更新控制并发。

> **状态：**模块源码已编写，尚未与 Python 问答服务接通；原开发环境没有 JDK/Maven，尚未完成本地编译或 Redis 联调。此仓库不提供学校身份认证，不能单独作为面向学生的生产网关。

## 结构与职责

```text
pom.xml                         Spring Boot 3 / MyBatis-Plus / Redisson 依赖
src/main/java/...               内网会话状态接口与锁控制
src/main/resources/schema.sql   H2 演示表结构
src/main/resources/application.yml  本机配置
```

`POST /internal/conversations` 创建会话；`POST /internal/conversations/{id}/begin` 和 `/finish` 修改活跃生成状态。写操作先获取 Redisson 锁，再检查持久化状态和版本，防止锁过期后旧任务覆盖较新结果。

## 本地运行

需要 **JDK 17、Maven 和 Redis**。先提供内网服务令牌与 Redis 地址：

```bash
export COMPANION_INTERNAL_TOKEN='replace-with-local-secret'
export COMPANION_REDIS_ADDRESS='redis://127.0.0.1:6379'
mvn test
mvn spring-boot:run
```

Windows PowerShell：

```powershell
$env:COMPANION_INTERNAL_TOKEN='replace-with-local-secret'
$env:COMPANION_REDIS_ADDRESS='redis://127.0.0.1:6379'
mvn test
mvn spring-boot:run
```

默认监听 `127.0.0.1:8081`，数据写入 `data/gateway`（H2 演示库）。内网请求须携带 `X-Service-Token`；令牌只用于调用方认证，学生身份仍须由学校网关先行核验。不要将示例令牌用于公开环境。

## 接口示例

```http
POST /internal/conversations HTTP/1.1
X-Service-Token: <internal-token>
Content-Type: application/json

{"studentId":"demo-2026"}
```

`begin` 和 `finish` 的 JSON 请求体均为 `{"studentId":"demo-2026","generationId":"<uuid>"}`。调用方应保证生成 ID 与 Python 服务的请求 ID 关联。

## 后续工作

1. 在具备 Java 环境的 CI/开发机编译运行并修复兼容问题。
2. 接入学校身份与正式关系数据库，替换 H2 演示库。
3. 与 Python 问答服务定义、验证跨服务状态机和失败补偿。
4. 增加 Java 集成测试、监控和审计。
