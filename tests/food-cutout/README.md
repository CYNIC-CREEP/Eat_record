# 餐图抠图测试样本

用户于2026-11-17提供九个文件。八张JPEG为原始输入，1867.png为既有抠图结果，已观察到木桌残留，其原图配对待确认。

Beta 2 增加蛋挞正面、侧面、咬开三个 JPEG 样本及一张首页布局参考图。三张蛋挞照片均为 1279×1706 并带 Display P3 色彩配置。首页参考图只用于布局规划。

Beta 3 增加 `cream-topped-drink` 样本，检验自动精修保住杯身、奶油顶与细勺柄，同时去除背景人影和椅背。桌面对照位于 `build/v064b3/drink-automatic-comparison.png`。

原文件按字节复制到images，文件名与SHA256映射保存在cases.json。图片用于本机回归，Git 忽略本地 images 和 cases.json，构建仅收集assets与res。

当前保留目标为食物、盘碗及贴近主体的餐具。背景中的手、桌面、盒盖应移除。桌面基线复现了1859、1860、1862、1863和1865的背景残留，这些原图优先复测。

cases.json的priority越小越先运行。issueStatus区分reported、observed和pending_review。后续重复失败记录到reviews并按实际失败次数排序，新增失败类型及改善结果须附本轮输出位置。

复测可运行 `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-food-cutout.ps1 -Evaluate`。脚本使用本机 MSVC 编译共享 C++ 策略并检查样本摘要，按失败次数与优先级读取原图，生成蒙版、候选结果与 `report.json`。以 Beta 2 的导入及框选逻辑复测时，使用 `scripts/evaluate-food-cutout.py` 的 `--preserve-original --selection-detail` 参数。Python 依赖使用 `build/deps` 中的 MNN、Pillow、NumPy 及 OpenCV 缓存。

`selectionBox` 保存人工框选评测范围，坐标相对原图归一化。桌面 MNN 结果用于比较候选及人工复核。Beta 2 侧面和咬开样本采用中心提示候选，咬口仍有轻微手套残留。正面维持原框选结果。Android 抠图交互与手机显示效果待安装验证。
