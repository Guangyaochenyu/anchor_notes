# 锚点笔记 · GitHub 相似项目调研

> 调研日期：2026-12-16。星标、许可证、最近推送时间均为当日 GitHub REST API 数据。
> 覆盖范围：课堂/会议采集与转写、板书 OCR 与对齐、端侧推理、知识图谱、课堂答疑、多设备接续、P2P 直连、Git 式协作。

## 结论

GitHub 上没有覆盖这套设想全貌的项目，但每个能力块都有成熟或半成熟的对应物。真正空白的是三处：

1. 课堂实时提问闭环（学生提问 → 老师端 → 判断是否回答 → 片段回传）
2. 知识图谱的"科技树"式呈现（区分已授课与未授课）
3. AI 驱动的跨设备接续与预测调度

对项目定位的判断：前半确实是拥挤的"AI 会议/课堂记录"赛道（meetily 3.3 万星）；后半对应的版本化、同步、留痕都有成熟底座，但"AI 理解任务 + 换设备接续 + 预测预调度"这一层没找到开源实现。

## 1. 最接近核心的部分：录制 → 转写 → 板书对齐 → 笔记

| 项目 | ★ | 做了什么 | 与本项目的差异 |
|---|---|---|---|
| [drpwchen/lecture-to-notes](https://github.com/drpwchen/lecture-to-notes) | 130 | 讲座/会议录音 → 结构化笔记，加视频、转写、摘要同步联动的 HTML 阅读器；本地 GPU 跑 Whisper、抽帧、OCR 和视觉模型；目标是每条结论都能挂回转写时刻和当时的幻灯片 | 桌面端、事后批处理；没有实时、手机端、知识图谱和多设备 |
| [prpcabsr/CourseNoteStudio](https://github.com/prpcabsr/CourseNoteStudio) | 3 | 板书逐帧追踪，擦除前保存最完整的一屏；语音转写与板书按时间轴对齐；"AI 补充"用批注区分课上讲过和没讲过的内容 | Windows + 本地模型；没有手机端和知识图谱 |
| [0xdtee/eeclass](https://github.com/0xdtee/eeclass) | 5 | 实时课堂字幕、师生声纹分离、重点标记、拍板书对齐时间线；课后出总结、考点、模拟卷和闪卡自测 | iPad/笔记本，识别跑 CPU；纠错与总结可接入 DeepSeek |
| [xingaorpw/lecture-video-to-notes](https://github.com/xingaorpw/lecture-video-to-notes) | 1 | 逐字稿 + 讲义 DOCX + 课件 PPTX；低置信转写标 [ASR存疑]、口误标 [口误修正]、外部补充标 [补充] | Windows 脚本流水线，没有交互式修正 |
| [ysyecust/lecture-to-notes](https://github.com/ysyecust/lecture-to-notes) | 335 | 视频课 → 中文 LaTeX 讲义与网页；字幕五级回退，配图带时间脚注 | 只做视频课；是 AI 编程工具的技能脚本 |
| [sabique-islam/wings](https://github.com/sabique-islam/wings) | 14 | 浏览器内 Whisper 端侧转写 + 本地文件库 + 白板 | 存储和协作可选云端，课堂对齐能力弱 |

板书 OCR 本身没有强项目：搜 "whiteboard OCR" 只有 87 个结果，专门的板书识别都在 ★11 以下（如 [EasyScan-OCR-Whiteboard](https://github.com/zahid58/EasyScan-OCR-Whiteboard)）。中文关键词下也只有 lecture2pdf、mengren-learning、MathInk 这类 ★0–1 的小项目。

## 2. 前半像会议记录：确实拥挤

| 项目 | ★ | 说明 |
|---|---|---|
| [Zackriya-Solutions/meetily](https://github.com/Zackriya-Solutions/meetily) | 33,527 | 端侧 Whisper/Parakeet 转写 + 说话人分离，Windows/macOS/Linux，MIT |
| [FrigadeHQ/yogurt](https://github.com/FrigadeHQ/yogurt) | 4,942 | 全在本机的私有 AI 会议笔记 |
| [amicalhq/prismical](https://github.com/amicalhq/prismical) | 180 | 会议、讲座、语音笔记，whisper.cpp 端侧转写，MIT |

同类的还有 humla（★376）、OpenWhisper（★350）、local-ai-note-taker（★237）等十几个，全是桌面端。

## 3. 手机端与端侧推理：轮子齐全，但没有课堂全流程

| 用途 | 项目 | ★ |
|---|---|---|
| 离线语音 | [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)（ASR、说话人分离、VAD，覆盖 Android、iOS、arm32） | 16,659 |
| 离线语音 | [ggml-org/whisper.cpp](https://github.com/ggml-org/whisper.cpp) | 56,163 |
| 中文语音 | [modelscope/FunASR](https://github.com/modelscope/FunASR)、[QwenAudio/SenseVoice](https://github.com/QwenAudio/SenseVoice) | 21,320 / 9,935 |
| OCR | [PaddlePaddle/PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR)、[RapidAI/RapidOCR](https://github.com/RapidAI/RapidOCR) | 94,532 / 8,835 |
| 推理引擎 | [ggml-org/llama.cpp](https://github.com/ggml-org/llama.cpp)、[mlc-ai/mlc-llm](https://github.com/mlc-ai/mlc-llm)、[alibaba/MNN](https://github.com/alibaba/MNN)、[pytorch/executorch](https://github.com/pytorch/executorch)、[google-ai-edge/LiteRT](https://github.com/google-ai-edge/LiteRT) | 139,276 / 23,469 / 16,796 / 5,229 / 3,705 |
| 手机端现成 App | [a-ghorbani/pocketpal-ai](https://github.com/a-ghorbani/pocketpal-ai)、[ciddwd/overlay-translator](https://github.com/ciddwd/overlay-translator)（端侧 OCR + 离线 LLM）、[vilassn/whisper_android](https://github.com/vilassn/whisper_android) | 10,445 / 1,574 / 699 |

课堂类里带手机端的只有零星小项目：[purshottamrakesh/Class-Snap](https://github.com/purshottamrakesh/Class-Snap)（★6，Flutter 离线课件库 + 端侧 RAG）和 [Chouwzi/Keyleaf](https://github.com/Chouwzi/Keyleaf)（★3，实时课堂录音 + 流式笔记 + 问答）。NPU 加速方面 LiteRT、ExecuTorch、MNN 是现成路径；那个宣称"llama.cpp + LiteRT NPU/GPU + Gemini Nano 三引擎"的 android-inference-engine 只有 ★1。

## 4. 知识图谱：抽取成熟，"科技树"没人做

抽取与检索：[microsoft/graphrag](https://github.com/microsoft/graphrag)（★37,097）、[HKUDS/LightRAG](https://github.com/HKUDS/LightRAG)（★41,183）、[OSU-NLP-Group/HippoRAG](https://github.com/OSU-NLP-Group/HippoRAG)（★4,190）、[getzep/graphiti](https://github.com/getzep/graphiti)（★33,603，带时序）。

从课程内容生成概念图的小工具：[openimpactai/KnowledgeGrapher](https://github.com/openimpactai/KnowledgeGrapher)（★13）、[tasnem-tech/skillmap](https://github.com/tasnem-tech/skillmap)（★18）。

"已授课 / 未授课分支"的科技树式呈现：没有找到现成项目。

## 5. 后半像 Git：底座成熟

| 方向 | 项目 | ★ |
|---|---|---|
| 直连互传 | [localsend/localsend](https://github.com/localsend/localsend)、[schollz/croc](https://github.com/schollz/croc) | 104,147 / 41,180 |
| 持续同步 | [syncthing/syncthing](https://github.com/syncthing/syncthing) | 91,752 |
| 设备互联 | [KDE/kdeconnect-kde](https://github.com/KDE/kdeconnect-kde) | 4,267 |
| CRDT 底座 | [yjs/yjs](https://github.com/yjs/yjs)、[automerge/automerge](https://github.com/automerge/automerge) | 23,194 / 6,797 |
| 本地优先知识库 | [toeverything/AFFiNE](https://github.com/toeverything/AFFiNE)、[siyuan-note/siyuan](https://github.com/siyuan-note/siyuan)、[logseq/logseq](https://github.com/logseq/logseq) | 82,953 / 47,717 / 45,891 |
| Git 存笔记 | [GitJournal/GitJournal](https://github.com/GitJournal/GitJournal)（2026-05 后未更新） | 4,259 |
| 协作留痕 | [overleaf/overleaf](https://github.com/overleaf/overleaf)（协作 LaTeX + Git）、[ether/etherpad](https://github.com/ether/etherpad)（带时间轴回放） | 18,428 / 18,671 |

## 6. 三处空白

- 课堂提问闭环（学生呢喃提问 → 老师端 → 判断是否回答 → 截取片段回传）：搜 "classroom question detection" 只有 4 个结果，全是 ★0；最接近的是 [hemanth1914-stack/Class-Pulse](https://github.com/hemanth1914-stack/Class-Pulse)（★3，学生匿名示意困惑，老师实时看到）。[THU-MAIC/OpenMAIC](https://github.com/THU-MAIC/OpenMAIC)（★47,574）虽是"AI 课堂"，但方向相反：它让 AI 授课，不采集真实课堂。
- 跨设备任务接续：搜 "cross-device continuity sync" 只有 ★0 的个人项目。
- 设备使用预测与预调度：搜 "app usage prediction android" 只有 ★0–2 的学生项目。

"学生获得帮助后的表现提升"属于效果评估维度，这一轮没有专门检索对应项目。

## 7. 对项目的意义

可直接复用的轮子：

- 转写：sherpa-onnx 或 whisper.cpp
- 板书与幻灯片 OCR：PaddleOCR 或 RapidOCR
- GPU/NPU 推理：LiteRT、MNN、ExecuTorch
- 端侧 LLM：llama.cpp 或 MLC LLM
- 知识抽取：LightRAG / GraphRAG
- 多端合并：Yjs / Automerge
- 直连互传：Syncthing / LocalSend

需要自己做的：

- 板书变化检测与"擦除前抢救"
- 讲解与板书对齐
- 置信度可视化与人工修正
- 课堂提问闭环
- 知识树与授课状态
- 跨设备接续与预测调度

## 8. 注意事项

- 高相关的课堂项目星标普遍很低（★0–130），多是个人项目或 AI 编程工具的技能脚本，成熟度不能保证。
- SiYuan、Logseq、Overleaf、CryptPad、GitJournal 是 AGPL/GPL，闭源商用要注意；完整清单见第 9 节。
- 未核实：这些项目在低端机上的实际性能，以及 README 之外的实现细节。

## 9. 开源协议

> 核对日期：2026-12-16。来源分两种：GitHub API 的许可字段（标注 API），以及直接读仓库 LICENSE/COPYING 原文或 README（标注文本）。这里整理的是项目代码的许可，不含模型权重和第三方依赖。

### 9.1 宽松协议（MIT / Apache-2.0 / BSD）

| 项目 | 协议 | 来源 |
|---|---|---|
| [drpwchen/lecture-to-notes](https://github.com/drpwchen/lecture-to-notes) | MIT | 文本 |
| [prpcabsr/CourseNoteStudio](https://github.com/prpcabsr/CourseNoteStudio) | MIT | API |
| [0xdtee/eeclass](https://github.com/0xdtee/eeclass) | MIT | 文本 |
| [xingaorpw/lecture-video-to-notes](https://github.com/xingaorpw/lecture-video-to-notes) | MIT | API |
| [zahid58/EasyScan-OCR-Whiteboard](https://github.com/zahid58/EasyScan-OCR-Whiteboard) | MIT | 文本 |
| [pengzh23/lecture2pdf](https://github.com/pengzh23/lecture2pdf) | MIT | 文本 |
| [longpeng1413/mengren-learning](https://github.com/longpeng1413/mengren-learning) | MIT | 文本 |
| [chengkai7300/MathInk](https://github.com/chengkai7300/MathInk) | MIT | 文本 |
| [Zackriya-Solutions/meetily](https://github.com/Zackriya-Solutions/meetily) | MIT | API |
| [FrigadeHQ/yogurt](https://github.com/FrigadeHQ/yogurt) | MIT | API |
| [amicalhq/prismical](https://github.com/amicalhq/prismical) | MIT | 文本 |
| [michaelwilhelmsen/humla](https://github.com/michaelwilhelmsen/humla) | MIT | 文本 |
| [Knuckles92/OpenWhisper](https://github.com/Knuckles92/OpenWhisper) | MIT | 文本 |
| [lynote-ai/local-ai-note-taker](https://github.com/lynote-ai/local-ai-note-taker) | MIT | 文本 |
| [hemanth1914-stack/Class-Pulse](https://github.com/hemanth1914-stack/Class-Pulse) | MIT | 文本 |
| [THU-MAIC/OpenMAIC](https://github.com/THU-MAIC/OpenMAIC) | MIT | API |
| [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | Apache-2.0 | API |
| [ggml-org/whisper.cpp](https://github.com/ggml-org/whisper.cpp) | MIT | API |
| [modelscope/FunASR](https://github.com/modelscope/FunASR) | MIT（源码） | 文本 |
| [QwenAudio/SenseVoice](https://github.com/QwenAudio/SenseVoice) | MIT（源码） | 文本 |
| [PaddlePaddle/PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) | Apache-2.0 | API |
| [RapidAI/RapidOCR](https://github.com/RapidAI/RapidOCR) | Apache-2.0 | API |
| [ggml-org/llama.cpp](https://github.com/ggml-org/llama.cpp) | MIT | API |
| [mlc-ai/mlc-llm](https://github.com/mlc-ai/mlc-llm) | Apache-2.0 | API |
| [alibaba/MNN](https://github.com/alibaba/MNN) | Apache-2.0 | API |
| [google-ai-edge/LiteRT](https://github.com/google-ai-edge/LiteRT) | Apache-2.0 | API |
| [pytorch/executorch](https://github.com/pytorch/executorch) | BSD 三条款变体（第三条点名 Meta，GitHub 标为"其他"） | 文本 |
| [a-ghorbani/pocketpal-ai](https://github.com/a-ghorbani/pocketpal-ai) | MIT | API |
| [ciddwd/overlay-translator](https://github.com/ciddwd/overlay-translator) | Apache-2.0 | 文本 |
| [vilassn/whisper_android](https://github.com/vilassn/whisper_android) | MIT | API |
| [local-ai-mobile/android-inference-engine](https://github.com/local-ai-mobile/android-inference-engine) | Apache-2.0 | API |
| [microsoft/graphrag](https://github.com/microsoft/graphrag) | MIT | API |
| [HKUDS/LightRAG](https://github.com/HKUDS/LightRAG) | MIT | API |
| [OSU-NLP-Group/HippoRAG](https://github.com/OSU-NLP-Group/HippoRAG) | MIT | API |
| [getzep/graphiti](https://github.com/getzep/graphiti) | Apache-2.0 | API |
| [openimpactai/KnowledgeGrapher](https://github.com/openimpactai/KnowledgeGrapher) | MIT | 文本 |
| [tasnem-tech/skillmap](https://github.com/tasnem-tech/skillmap) | MIT | 文本 |
| [localsend/localsend](https://github.com/localsend/localsend) | Apache-2.0 | API |
| [schollz/croc](https://github.com/schollz/croc) | MIT | API |
| [yjs/yjs](https://github.com/yjs/yjs) | MIT | 文本 |
| [automerge/automerge](https://github.com/automerge/automerge) | MIT | API |
| [ether/etherpad](https://github.com/ether/etherpad) | Apache-2.0 | API |

### 9.2 弱传染（MPL-2.0）

| 项目 | 协议 | 来源 |
|---|---|---|
| [syncthing/syncthing](https://github.com/syncthing/syncthing) | MPL-2.0 | API |

### 9.3 强传染（GPL / AGPL）

| 项目 | 协议 | 来源 |
|---|---|---|
| [ysyecust/lecture-to-notes](https://github.com/ysyecust/lecture-to-notes) | GPL-3.0 | 文本 |
| [sabique-islam/wings](https://github.com/sabique-islam/wings) | AGPL-3.0 | 文本 |
| [KDE/kdeconnect-kde](https://github.com/KDE/kdeconnect-kde) | GPL v2 与 GPL v3 双许可 | 文本 |
| [siyuan-note/siyuan](https://github.com/siyuan-note/siyuan) | AGPL-3.0 | API |
| [logseq/logseq](https://github.com/logseq/logseq) | AGPL-3.0 | API |
| [GitJournal/GitJournal](https://github.com/GitJournal/GitJournal) | AGPL-3.0 | API |
| [overleaf/overleaf](https://github.com/overleaf/overleaf) | AGPL-3.0 | API |
| [cryptpad/cryptpad](https://github.com/cryptpad/cryptpad) | AGPL-3.0 | API |

### 9.4 分段许可

| 项目 | 协议 | 来源 |
|---|---|---|
| [toeverything/AFFiNE](https://github.com/toeverything/AFFiNE) | 客户端与编辑器为 MIT；packages/backend 与 packages/common/native 为 AFFiNE 企业版许可：生产环境使用需有效订阅，开发和测试可免费 | 文本 |

### 9.5 未声明许可证

| 项目 | 情况 |
|---|---|
| [purshottamrakesh/Class-Snap](https://github.com/purshottamrakesh/Class-Snap) | 无 LICENSE 文件；README 的 License 小节只有一句署名，没有许可条款 |
| [Chouwzi/Keyleaf](https://github.com/Chouwzi/Keyleaf) | 无 LICENSE 文件；README 未见许可声明 |

### 9.6 使用时要注意的点

- 宽松协议（MIT / Apache-2.0 / BSD）：可闭源复用，义务主要是保留版权声明和许可证文本；Apache-2.0 另有专利授权与变更声明条款。
- MPL-2.0（Syncthing）：文件级弱传染，改动其源文件的部分需以 MPL 发布。
- GPL / AGPL：并入闭源产品通常会触发源码披露义务，AGPL 还覆盖网络服务场景；以独立进程调用是否构成衍生作品需要逐案判断。
- 未声明许可证：默认保留所有权利，不能直接使用。
- 模型权重另有许可：FunASR 和 SenseVoice 的源码是 MIT，但预训练权重单独授权，模型卡上会指向 FunASR 模型开源许可协议。
- 以上是许可证事实的整理，不构成法律意见；商用前请自行核对各仓库的 LICENSE 原文。

## 附：检索方法

- GitHub API 搜索词：meeting notes transcription AI、lecture notes transcription、whiteboard OCR、on-device LLM android、lecture video notes、classroom AI student teacher、lecture notes android、student question classroom real-time、cross-device continuity sync、app usage prediction android、knowledge graph visualization learning、板书 识别、课堂 转写 笔记、classroom question detection、whisper android transcription。
- 逐仓库核对：api.github.com/repos/{owner}/{repo}（星标、许可证、最近推送、是否归档）。
- README 精读：drpwchen/lecture-to-notes、prpcabsr/CourseNoteStudio、0xdtee/eeclass、sabique-islam/wings、amicalhq/prismical、ysyecust/lecture-to-notes、xingaorpw/lecture-video-to-notes。
