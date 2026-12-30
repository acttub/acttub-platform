# 발음 채점 서비스(SOMA-606). CPU 전용이고 모델은 빌드 때 받아 넣는다 — 실행 중에는 밖으로 나가지 않는다.
FROM python:3.12-slim
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg libsndfile1 curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
# 이미지가 쓰는 모델은 여기서 정한다(pronscore.py 의 기본값은 이미지 밖에서 돌릴 때만 쓴다). 코드보다 먼저 받아 코드만 바뀐 이미지가
# 이 층을 그대로 쓰게 한다. 모델 저장소는 남의 것이라 커밋까지 정해 그쪽이 바뀌어도 같은 모델을 받는다.
ENV HF_HOME=/models PRON_MODEL=slplab/wav2vec2-xls-r-300m_phone-mfa_korean PRON_MODEL_REVISION=e26ff9dfb62169acf445d0060ef56863c018b20e
# 그 커밋에는 pytorch_model.bin 만 있다. transformers 는 bin 을 받으면 safetensors 변환본(같은 가중치 1.26GB, 다른
# 리비전)도 받아 두는데 실행 때(오프라인)는 bin 만 읽으므로 받지 않게 한다.
RUN DISABLE_SAFETENSORS_CONVERSION=1 python -c "import os; from transformers import Wav2Vec2ForCTC, Wav2Vec2Processor; name, revision = os.environ['PRON_MODEL'], os.environ['PRON_MODEL_REVISION']; Wav2Vec2Processor.from_pretrained(name, revision=revision); Wav2Vec2ForCTC.from_pretrained(name, revision=revision)"
COPY pronscore.py acoustics.py app.py ./
ENV HF_HUB_OFFLINE=1 TRANSFORMERS_OFFLINE=1 PRON_THREADS=2 OMP_NUM_THREADS=2
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s CMD curl -fsS http://localhost:8000/health || exit 1
# 모델과 코드는 읽기만 하고 받은 녹음은 /tmp 에 잠깐 둔다.
RUN useradd --system --no-create-home app
USER app
CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
