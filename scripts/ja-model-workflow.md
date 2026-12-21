# ja-model-v3 CI 托管规格

日语模型包约 620MB，浏览器上传不可行，改由 CI 转换生成。
App 端（JaModel.kt）先下 `ja_manifest.json`，按其中 `files`
清单（name/size/sha256）校验其余文件，所以 CI 转换出的哈希
不必与本地构建一致；清单拿不到时才用 App 内硬编码兜底。

## 做法：在 release workflow 里加一步（推荐）

在现有 `.github/workflows/release.yml` 的 fetch-assets 之后、
构建 APK 之前（或独立 job），加：

```yaml
      - name: Ensure ja-model-v3 release
        env:
          GH_TOKEN: ${{ secrets.GITHUB_TOKEN }}
        run: bash scripts/ci-ja-model.sh
```

要求：

- workflow 已有 `permissions: contents: write`（建 Release 需要）。
- runner 自带 python3 / curl / unzip / gh；脚本自己 pip 装
  `genie-tts==2.0.2`（含 torch CPU，首次约几分钟）。
- 脚本幂等：`ja-model-v3` Release 已存在就直接跳过，不重复
  转换；要重建时手动跑并设 `FORCE_JA_MODEL=1`（资产 --clobber）。
- 磁盘：底座权重约 355MB + GenieData 约 370MB + staging
  约 620MB，GitHub runner 默认空间够。

## 脚本流程（scripts/ci-ja-model.sh）

1. 若 `ja-model-v3` 已存在且未 FORCE，退出。
2. pip 装 Genie-TTS 2.0.2 + onnx/numpy/huggingface_hub。
3. 下载官方底座权重：HF `lj1995/GPT-SoVITS` 的 `s1v3.ckpt`
   与 `v2Pro/s2Gv2ProPlus.pth`；HF `High-Logic/Genie` 的
   `GenieData/chinese-hubert-base/*` 与
   `GenieData/speaker_encoder.onnx`。
   （转换会加载 pickle 权重，只用官方发布、只在 CI 跑。）
4. `genie_tts.convert_to_onnx` 转 ONNX 到 `tts_models/`。
5. 从 Maven 拉 onnxruntime-android 1.28.0 AAR，取出 arm64
   `libonnxruntime4j_jni.so`。
6. `scripts/make-ja-model.py` 组包到 staging，生成
   `ja_manifest.json`（`models` 外部权重布局 + `files` 清单）。
7. `gh release create ja-model-v3 --latest=false` 上传 staging
   全部文件；已存在则 `gh release upload --clobber`。

## 资产清单（staging，共 15 个文件）

t2s_encoder_fp32.onnx/.bin、t2s_first_stage_decoder_fp32.onnx、
t2s_stage_decoder_fp32.onnx、t2s_shared_fp16.bin、
vits_fp32.onnx、vits_fp16.bin、prompt_encoder_fp32.onnx、
prompt_encoder_fp16.bin、chinese-hubert-base.onnx、
chinese-hubert-base_weights_fp16.bin、speaker_encoder.onnx、
speaker_encoder_fp16.bin、libonnxruntime4j_jni.so、
ja_manifest.json

## 注意

- `--latest=false` 必须保留，别抢 App 更新检查的 Latest。
- 转换产物哈希每次可能不同，App 靠清单校验，不要再把哈希
  写死进 App 当唯一标准（硬编码仅兜底）。
- 若 Genie-TTS 新版改了转换布局，先本地跑 make-ja-model.py
  核对资产名与 JaEngine 期望一致，再升脚本里的版本号。
