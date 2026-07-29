"""Generate NotiNomi's independently licensed route-test prompt.

Model: hexgrad/Kokoro-82M-v1.1-zh (Apache-2.0)
Voice: zf_001, a built-in model voice; no NOMI recording is used.
"""

from pathlib import Path

import numpy as np
import soundfile as sf
import torch
from kokoro import KModel, KPipeline


REPO_ID = "hexgrad/Kokoro-82M-v1.1-zh"
VOICE = "zf_001"
SAMPLE_RATE = 24_000
SPEED = 0.98
EDGE_SILENCE_SECONDS = 0.25
TEXT = "你好，我是诺提诺米。双向通信测试开始，请说一句话。"
OUTPUT = (
    Path(__file__).resolve().parents[1]
    / "app/src/main/res/raw/test_prompt.wav"
)


def main() -> None:
    torch.manual_seed(20260729)
    device = "mps" if torch.backends.mps.is_available() else "cpu"
    model = KModel(repo_id=REPO_ID).to(device).eval()
    pipeline = KPipeline(
        lang_code="z",
        repo_id=REPO_ID,
        model=model,
    )
    result = next(pipeline(TEXT, voice=VOICE, speed=SPEED))
    audio = result.audio.detach().cpu().numpy().astype(np.float32)

    peak = float(np.max(np.abs(audio))) or 1.0
    audio = audio * (10 ** (-1.5 / 20)) / peak
    silence = np.zeros(
        int(SAMPLE_RATE * EDGE_SILENCE_SECONDS),
        dtype=np.float32,
    )
    final = np.concatenate((silence, audio, silence))
    sf.write(OUTPUT, final, SAMPLE_RATE, subtype="PCM_16")

    print(f"voice={VOICE}")
    print(f"sample_rate={SAMPLE_RATE}")
    print(f"duration_seconds={len(final) / SAMPLE_RATE:.3f}")
    print(f"output={OUTPUT}")


if __name__ == "__main__":
    main()
