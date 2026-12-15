# DbsdwWatch decider, clip renderer and review bot, for node1: CPU only, AVX2, little RAM.
# The model is not baked in: fetch-model.sh downloads it into the volume mounted at /model.

FROM debian:bookworm-slim AS scorer
ARG LLAMA_COMMIT=441df11f65ea0b6d0c72965aaf70c8241070ddcb
ARG JEV_REV=b8356a83beb560cf34cbe6f9a20c2076e1b532d3
RUN apt-get update && apt-get install -y --no-install-recommends build-essential cmake git ca-certificates curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /src
RUN git init llama.cpp && cd llama.cpp \
    && git remote add origin https://github.com/ggml-org/llama.cpp \
    && git fetch --depth 1 origin "$LLAMA_COMMIT" && git checkout FETCH_HEAD
# node1 is a QEMU CPU with AVX2/FMA/F16C and no AVX-512: no -march=native, fixed flags instead.
RUN cmake -S llama.cpp -B llama.cpp/build -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON \
      -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TOOLS=OFF \
      -DLLAMA_CURL=OFF -DGGML_NATIVE=OFF -DGGML_AVX=ON -DGGML_AVX2=ON -DGGML_FMA=ON -DGGML_F16C=ON \
    && cmake --build llama.cpp/build -j 2 --target llama
RUN curl -fsSL -o jev_score.cpp \
      "https://huggingface.co/chaoliangUNSW/Jev-Style-0.8B-Decision-v3-GGUF/resolve/$JEV_REV/jev_score.cpp" \
    && grep -q "mp.n_gpu_layers = ngl;" jev_score.cpp \
    # node1 RAM: no CPU weight repacking, so the weights stay mmapped file pages instead of a ~0.5 GB anon copy.
    && sed -i 's/mp.n_gpu_layers = ngl;/mp.n_gpu_layers = ngl; mp.use_extra_bufts = false;/' jev_score.cpp \
    && LIB=$(dirname "$(find llama.cpp/build -name libllama.so | head -n1)") \
    && mkdir -p /out/lib && cp -a "$LIB"/*.so* /out/lib/ \
    && c++ -std=c++17 -O2 -Wall -Wno-unused-function -Illama.cpp/include -Illama.cpp/ggml/include -Illama.cpp/vendor \
       jev_score.cpp -o /out/jev-score -L"$LIB" -lllama -lggml -lggml-base -Wl,-rpath,/opt/jev/lib

FROM python:3.12-slim-bookworm
# ffmpeg + DejaVu for the case clips, discord.py for the review bot.
RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 curl ffmpeg fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/* \
    && pip install --no-cache-dir "tokenizers==0.23.2" "numpy==2.5.3" "pillow==11.3.0" "discord.py==2.5.2" "PyMySQL==1.1.1"
COPY --from=scorer /out/lib /opt/jev/lib
COPY --from=scorer /out/jev-score /opt/jev/jev-score
COPY decider/ /app/
COPY fetch-model.sh /app/
ENV LD_LIBRARY_PATH=/opt/jev/lib JEV_SCORE_BIN=/opt/jev/jev-score WATCH_MODEL_DIR=/model WATCH_DATA=/data PYTHONUNBUFFERED=1
# Every web request runs in a new thread, and glibc gives threads their own malloc arena that keeps freed numpy
# arrays: a burst of map tiles grew the decider past its 900 MB and the kernel killed it. Two arenas keep it flat.
ENV MALLOC_ARENA_MAX=2
RUN useradd -u 10001 -m watch && mkdir -p /model /data && chown watch /model /data
USER watch
WORKDIR /app
# 8765: plugin API (token, internal network only). 8780: cheats.dbsdw.com (published on 127.0.0.1 for nginx).
EXPOSE 8765 8780
# Lowest priority on a host shared with game servers.
CMD ["ionice", "-c3", "nice", "-n", "19", "python", "app.py"]
