# GLFW 指针输入

当前工作分支为 Fabric 1.20.1，输入来自 GLFW 鼠标/键盘回调。MousePointer 把一只鼠标转换为固定 PointerId(0)、kind=MOUSE、canHover=true；GLFW 按钮 0..6 对应 PRIMARY/SECONDARY/AUXILIARY/BUTTON4..7，所有按钮共用同一独占者。未支持的按钮交回游戏。

每次按钮变化查询当前 GLFW 光标，并经真实 framebuffer/window 的逐轴比值映射。最终 Up 使用这次查询的位置。Move 保留完整按钮集合；无压力来源时按住 0.5、无按钮 0，不从压力推断生命周期。

窗口离开提交 Leave，失焦提交 Cancel。无法映射的输出同样取消，不用最后位置伪造 Up。键盘、字符、滚轮与拖放直接调用 Root 的 dispatch 入口，返回未消费后才交回原有 Minecraft 回调。Unicode 补充平面的字符拆为 UTF-16 单元送入核心。Minecraft.close 的注入在原生窗口与 GL 上下文销毁前关闭 Root，清理失败会记录并继续释放图形资源。

MousePointerTest 在 JVM 验证按键正规化、完整快照、最终位置、压力回退、Leave 和取消。完整 build 包含普通测试，不把渲染 GPU 用例或假输入当成多点硬件验证。

GLFW 1.20.1 回调没有原生 TOUCH/PEN 身份与笔压；系统兼容鼠标输入保持 MOUSE。真实多点、笔压与原生表面捕获未在本次硬件验收。本次只迁移当前分支，不修改其他 MC/加载器版本分支。
