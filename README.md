# 青桥

青桥（QingBridge）是一个在 Android 手机本地运行的个人桥接应用：把微信 iLink 机器人与当前 ChatGPT 套餐授权连接起来，让配对微信账号发来的私聊文字交给模型生成回复，再由本机发回微信。

> **非官方项目声明**：本项目是第三方个人开源项目，与 OpenAI、腾讯及其关联公司没有任何隶属、合作、赞助或认可关系，也未获得其官方授权。项目名称中的「微信」「iLink」「OpenAI」「ChatGPT」仅用于说明兼容的接口和服务，相关商标归各自权利人所有。

## 下载

- [青桥.apk](dist/青桥.apk)（279,214 字节）
- SHA-256：`c63b08f448089b96695712c9a4827f1bd37a2ff53b30340eee2eee784f7956e6`
- 这是使用 `QingBridge Personal Local Build` 自签名证书构建的安装包；如需自行构建，请参考下面的「快速开始」。
- 安装前请核对上面的 SHA-256，且仅在确认信任构建来源后安装。

## 功能

- 使用「Continue with ChatGPT」在系统浏览器完成 OpenAI 个人本机应用授权，无需 API Key。
- 查看当前账号实际可用的模型，并按所选账号的套餐额度使用。
- 用微信扫码连接 iLink 机器人，通过六位数字完成配对。
- 只处理配对微信账号发给该机器人的私聊文字；群聊、图片、语音和单独的数字不会触发模型。
- 保留近四轮上下文，支持 `/清空` 清除上下文。
- 消息去重，避免重复回复；支持在界面或通知中随时停止。
- 账号资料、令牌、游标、配对关系和去重标识使用 Android Keystore 中密钥加密保存。
- 不使用广告、统计 SDK 或第三方中转服务。

## 原理

- Android 原生 Java 实现：`Main` 负责界面与交互，`Relay` 负责本机收发和前台服务，`Vault` 负责加密存储，`Login` 负责浏览器授权，`Wire` 负责消息格式、网络请求与流式结果。
- OpenAI 授权采用 OAuth 形式的 PKCE 流程：应用在 `127.0.0.1` 上监听一次性回调端口，在系统浏览器中打开 OpenAI 授权页，回到应用后校验身份令牌。
- 微信侧通过 iLink 接口收发消息；二维码仅用于让本人扫码绑定机器人，六位数字用于确认配对。
- 消息经 HTTPS 发往微信和 OpenAI 服务；应用不内置 WebView、Cookie 共享或外部代理。
- 配置与凭据通过 AES-GCM 加密后保存在应用私有目录，密钥由 Android Keystore 管理。

## 快速开始

### 环境

- Android 10（API 29）或更高版本
- JDK 21
- Android SDK Platform 35、Build Tools 35.0.0
- [ZXing Core 3.5.3](https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar)
- `zip` 与 Bash

### 构建

克隆本仓库后，在项目根目录执行：

```bash
export PLATFORM=/path/to/android-35/android.jar
export BT=/path/to/build-tools/35.0.0
export ZXING=/path/to/core-3.5.3.jar
export QING_PASS='你自己生成的本地签名密码'
./build.sh
```

`QING_PASS` 仅用于在本机生成和签名，签名文件默认保存在源码目录之外的 `../work/local.p12`。不要把签名文件、密码或构建产物提交到仓库。`build.sh` 只输出到源码目录之外的 `../work/app`。

### 使用

1. 打开应用，点「Continue with ChatGPT」。在系统浏览器核对 OpenAI 授权页和应用名称「青桥」，选择账号并决定是否允许使用套餐；回到青桥检查可用模型。
2. 点「获取微信二维码」，用本人微信按官方提示确认。部分版本可能需要另一台屏幕辅助扫码。不要将二维码发给他人；如临时保存到相册，使用后检查相册及云端备份并删除。
3. 把应用显示的六位数字发给新连接的微信机器人完成配对（约十分钟窗口）。
4. 返回应用，点「开启微信回复」，再发一句「你好」验证。确认收到机器人回复才算全链路成功。
5. 可通过界面或通知停止服务；在应用内退出账号、清除本机微信连接，并到 ChatGPT 和微信设置中核实撤销状态。卸载会删除本机应用数据。

### 测试

```bash
export JSON_JAR=/path/to/json-20240303.jar
./test.sh
```

测试在桌面 JVM 上使用模拟 HTTPS 响应和本机回调，不连接真实账号。不同阶段的功能仍需以真机实际结果为准。

## 隐私说明

- 只处理配对微信账号发给该机器人的私聊文字，不读取微信好友聊天、通讯录、短信、麦克风，也不使用无障碍服务。
- 仅将用户发送的私聊文字和当前进程中的近四轮上下文发送给 OpenAI 以生成回复；不会读取 ChatGPT 已有会话或记忆。
- 账号资料、登录令牌、消息游标、配对关系和去重标识使用 Android Keystore 管理的密钥加密后保存在应用目录。
- 可选的本机登录码临时保存功能可能被相册同步到云端，请按需开启并及时清理。
- 应用通过 HTTPS 与微信和 OpenAI 服务通信，不集成广告、统计或第三方中转。
- 请勿向任何人发送登录码、配对码、令牌、密码或回调地址。

## 注意事项

- 这是个人项目，尚未完成所有真机双端登录与收发的完整验证，请自行评估风险后再使用。
- 需要自行准备 Android SDK 和 ZXing/org.json 依赖；仓库包含 `dist/` 下的APK，不包含签名文件和本地 SDK。
- 自行签名构建的版本与其他人交付的版本不能直接相互覆盖安装。
- 授权、地区、服务端策略、账号支持情况和额度以服务实际返回为准；遇到 403、授权失效或额度限制时，应用会停止并提示。
- 微信 iLink 接口、OpenAI 授权方式和服务条款可能变化；请遵守各服务的最新条款，仅使用自己的账号。
- 关闭后台任务、系统省电、网络不可用或会话失效都会影响消息收发；连接中断时可能需要本人重发。
- 本项目不提供任何绕过服务条款、批量注册、账号共享或其他滥用能力。

## 许可证

本项目采用 [MIT License](LICENSE) 开源：允许使用、复制、修改、合并、发布、分发、再许可和销售本软件，前提是保留版权声明和许可声明。软件按「原样」提供，不附带任何明示或暗示的担保；作者不对使用产生的任何索赔或损失负责。

第三方组件与参考实现的声明见 `assets/NOTICES.txt` 与 `assets/Apache-2.0.txt`。

## 参考

- [微信消息桥项目](https://github.com/gfydfhcf/wechat-ilink-muse-bridge)
- [腾讯微信接入实现](https://github.com/Tencent/openclaw-weixin)
- [OpenAI 个人本机应用授权说明](https://developers.openai.com/siwc/token-sharing-open-source)
- [OpenAI 回复接口](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)
- [ZXing Core](https://github.com/zxing/zxing)
