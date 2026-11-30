FROM python:3.12.12-bookworm AS build
WORKDIR /build
COPY requirements.txt .
RUN python -m venv /opt/venv \
    && CMAKE_BUILD_PARALLEL_LEVEL=2 CMAKE_ARGS="-DGGML_NATIVE=OFF" \
       /opt/venv/bin/pip install --no-cache-dir -r requirements.txt

FROM python:3.12.12-slim-bookworm
WORKDIR /app
COPY --from=build /opt/venv /opt/venv
COPY --from=build /usr/lib/*-linux-gnu/libgomp.so.1* /opt/llama-libs/
COPY --chmod=644 main.py models.py ./
RUN mkdir -p /models && chown 10001:10001 /models
ENV HF_HOME=/models HF_HUB_DISABLE_IMPLICIT_TOKEN=1 HF_HUB_DISABLE_XET=1 \
    PATH=/opt/venv/bin:$PATH LD_LIBRARY_PATH=/opt/llama-libs
USER 10001:10001
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8000", "--no-access-log"]
