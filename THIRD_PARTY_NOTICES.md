# 第三方组件与许可说明

Kizuna 的源代码以 GNU Affero General Public License v3.0 发布，详见 [LICENSE](LICENSE)。

## 参考与衍生说明

- **PlainApp**（https://github.com/plainhub/plain-app）：Kizuna 的功能与界面设计参考了 PlainApp；PlainApp 以 AGPL-3.0 许可发布。若你分发或修改了复用自 PlainApp 的代码，请遵守 AGPL-3.0 的相应义务。

## 运行时/构建依赖与素材

- **Lucide Icons**（https://lucide.dev）：底部导航使用 `message-circle`、`house`、`settings` 图标的矢量路径，许可为 ISC License。
- **Shizuku**（https://github.com/RikkaApps/Shizuku）：Shizuku API/Provider 及其 AIDL/共享库用于 Shizuku 终端功能，许可为 Apache License 2.0。
- **ZXing**（https://github.com/zxing/zxing）：`core` 3.5.3 用于生成设置页访问二维码，许可为 Apache License 2.0。
- **AndroidX Annotation**：构建时依赖，许可为 Apache License 2.0。

构建工具与第三方依赖放在被 `.gitignore` 忽略的 `.buildtools/` 目录中，不随源码仓库提交。
