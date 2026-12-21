# MineOpenProxy

[下载最新版本](https://github.com/c9X61Q/MineOpenProxy/releases/latest) · [反馈问题](https://github.com/c9X61Q/MineOpenProxy/issues) · [MITNC-1.0](LICENSE)

Minecraft Java 版 26.3 的 Fabric 客户端模组。用服务器地址和端口绑定一个 mihomo 节点，服务器列表状态查询和加入游戏共用选择。无需在服务器端安装。

## 安装

1. 使用 Java 25 和 Fabric Loader 0.20.1，安装 Fabric API 0.170.0+26.3。
2. 把 `mineopenproxy-1.0.0.jar` 放进该游戏实例的 `mods` 文件夹。
3. 在「多人游戏 → 添加服务器 / 编辑服务器 → 代理…」中，首次使用会打开核心安装页。核对平台后点击「从 GitHub 下载并安装」。下载只在确认后开始，使用直连无需下载。
4. 如无法在游戏内访问 GitHub，点击「复制下载链接」，在浏览器中下载后将原始 .gz 或 .zip 拖入安装页，无需解压。文件必须与页面指定的版本和架构匹配。

核心来自 [MetaCubeX/mihomo v1.19.35](https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.35)，遵循 GPL-3.0。支持 Windows、Linux、macOS 的 x64 和 ARM64，按 JVM 架构选择。模组内置安装器和官方压缩包的 SHA-256 校验值，安装前会检查文件大小及哈希。核心单独保存在实例的 `config/mineopenproxy/core/v1.19.35/`，下次启动时检查已安装文件是否完整。

## 设置

在「多人游戏」中添加或编辑服务器。填写地址，点击地址旁的「代理…」。拖入 YAML、输入本地文件路径，或粘贴返回 YAML 的 HTTP(S) 订阅地址，点击「导入」。可搜索节点、分页选择，点击「保存到此地址」，再完成原版服务器编辑。选「恢复直连」并保存即可解除绑定。

- 保存按地址立即生效，退出原版编辑界面不会撤销。默认端口为 25565。同地址不同端口可独立设置。修改地址后请对新地址重新选择，旧地址保留原绑定。
- 导入上限为 8 MiB，读取根级 `proxies` 中有 server 和 port 的独立节点。策略组、外部 provider、链式代理、YAML 集合别名和 Base64 节点订阅不在支持范围内。只使用可信来源，优先 HTTPS。
- 重新导入可更新同名节点，影响所有使用该名称的地址。未出现在新文件中的旧节点保留。订阅 URL 不保存。节点凭据以明文存放在 `config/mineopenproxy/library.json`，请勿分享此文件。
- 系统代理、DNS、SRV、账号验证、资源包和其他模组的独立网络请求维持原设置。配置代理的服务器禁用原版旧协议直连探测。核心启动失败时不会自动直连。
- 每个活跃节点使用独立的 mihomo 进程和带认证的本机 SOCKS 端口，最后一条连接关闭约 20 秒后停止。多节点列表测速会短暂启动多个进程。

## 开发

使用 JDK 25 运行 `./gradlew build`，产物位于 `build/libs/`。Windows 使用 `gradlew.bat build`。设置环境变量 `MIHOMO_TEST_BIN` 为核心的绝对路径并运行 `./gradlew test --rerun-tasks`，可额外执行真实核心到本地 SOCKS 测试节点的转发测试。

设置环境变量 `MIHOMO_TEST_ARCHIVE` 为当前平台官方压缩包的绝对路径，可执行安装、重启识别与损坏检测测试。

## 许可证

本项目原创代码使用 [MIT + NO CLAUDE License（MITNC-1.0）](LICENSE)，标识为 `LicenseRef-MITNC-1.0`。除许可证指定的 Anthropic 及相关排除方外，允许使用、修改、分发与商业使用。再分发时须保留声明及第 2 节限制。完整条款以 LICENSE 为准。

许可证模板来自 [the-shop/mitnc](https://github.com/the-shop/mitnc)。本项目公开源码，采用带有特定主体限制的许可。依赖与外部核心的授权见[第三方声明](THIRD_PARTY_NOTICES.md)。
