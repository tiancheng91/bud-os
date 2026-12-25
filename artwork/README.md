# 芽芽美术资源

`scene.svg` 收录芽芽、草地、小鸡、收音机、绘本与星月封面。保留矢量源图供修改。Android 加载预先导出的透明 PNG，贴图只在编译前生成，无需应用启动时解析 SVG。

- 旧版图标位于 `android/res/mipmap-xxxhdpi/bud.png`。
- 自适应图标将 `drawable-nodpi/bud_face.png` 放在薄荷绿背景上。Android 桌面决定外轮廓。
- 界面线性图标为 Lucide 的 Android VectorDrawable 版本，许可见 [Lucide-LICENSE](Lucide-LICENSE)。
- 如需更新插图，在仓库外安装 Node.js 和 sharp 后运行 `NODE_PATH=/path/to/node_modules node artwork/render.cjs`。构建与运行 BudOS 均不需要 Node.js。
