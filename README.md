# 服装店扫码出入库

面向单店铺、两个库存地点的小型进销存系统。后端使用 Java 21、Spring Boot、MySQL、Redis，前端使用 Vue 与 Capacitor。两仓可分别过账和查询。

> **使用教程**：[https://javaking84.github.io/clothing/](https://javaking84.github.io/clothing/)

## 一期使用流程

1. 店主新增供货商，再录入货号、尺码、颜色、进货日期、进价及售价，把吊牌条码绑定到对应 SKU。
2. 入库选择仓库与供货商。扫码枪回车或原生 App 相机可识别条码，也可输入货号后选择尺码颜色。整箱一次填件数；撤销上一扫只删最后一笔。确认提交后库存增加。
3. 销售逐件识别确认，同款再次扫码会再加一件。录入实收金额与支付方式后确认整单出库。任意一件不足会显示余量、整单不扣库存；销售并发以服务端为准。
4. 库存矩阵按货号／品名、供货商、颜色及季节筛选，按尺码行及颜色列显示数量，也能通过条码查询。店主可看进价与毛利，店员只看自己的业绩。
5. 断网时，曾登录且加载过仓库／供应商的设备可继续录入条码与整单实收。确认过的单据先持久化在本机，联网时按原账号、原仓库、原请求编号自动补传。**看到「已入账」才表示服务端库存更新**；冲突记录及原因会保留。未确认的草稿不影响库存。

毛利采用同仓同 SKU **最近一次有效入库单价**，未入库过时回落到建档进价；不是 FIFO 或移动加权成本。旧版只保存条码的离线记录不自动过账，请在原设备上核对。调拨、退换货、挂账、盘点及完整打印流程尚未按门店端到端验收。

## 部署

首次部署使用空数据库。复制 .env.example 为 .env，分别生成数据库、消息队列密码和 JWT 密钥，至少配置一个店主。生产不导入演示库存或共享账号。

~~~sh
cp .env.example .env
chmod 600 .env
# 为每个密码和 JWT_SECRET 分别生成独立值，并在 .env 填写 BOOTSTRAP_ACCOUNTS。
openssl rand -hex 32
docker compose config --quiet
docker compose up -d --build
~~~

本机入口为 [localhost:8081](http://localhost:8081)。服务默认只绑定回环地址。门店手机接入时，用可信证书的 HTTPS 反向代理转发到本机 Web 端口，并将门店 HTTPS 源加入 CORS_ORIGINS；不公开 MySQL、Redis、RabbitMQ 或管理界面。Android/iOS 连接配置见[手机构建手册](docs/Mobile_Build_Guide.md)。

已有旧版数据库：先按[升级手册](docs/Upgrade_and_Acceptance.md)校验迁移与演示账号，再启动；不要删除或重新初始化旧卷。

## AI 试衣（可选）

侧边栏「AI 试衣」：选店内款或上传服装图，再传模特/顾客照片，生成试衣效果图，可下载发给顾客。店主与店员都有 `tryon:use` 权限，每人每日额度默认 20 次（只计成功生成）。

对接任何 OpenAI 兼容图像端点，在 .env 配置后重启即生效；不配置时页面提示未配置，其余功能不受影响：

~~~sh
AI_TRYON_BASE_URL=https://api.openai.com/v1   # 或 https://dashscope.aliyuncs.com/compatible-mode/v1 等
AI_TRYON_API_KEY=sk-...
AI_TRYON_MODEL=gpt-image-1                    # 或 qwen-image 等模型名
AI_TRYON_DAILY_QUOTA=20
~~~

生成同步返回（约 10~60 秒），前端已把图片压到长边 1280 再上传；任务全部落库（`biz_tryon_task`），失败也留痕可查。

## 验证

~~~sh
npm --prefix frontend ci
npm --prefix frontend run build
# DB_URL 必须指向专用测试数据库；用 DB_USER/DB_PASSWORD/REDIS_PORT 指定本地测试服务。
mvn -f backend/pom.xml test
~~~

集成测试通过真实 HTTP 请求和 MySQL/Redis 验证两人争抢末件、重放幂等、整单失败回滚、原仓入账、进价权限、停用账号及实收口径。测试夹具只从测试资源载入，异步 MQ 投递需单独验证。
