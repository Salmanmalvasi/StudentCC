FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    STUDENTCC_STATS_AUTH_MODE=production \
    STUDENTCC_STATS_DB=/data/statistics.sqlite3

RUN groupadd --gid 10001 studentcc \
    && useradd --uid 10001 --gid studentcc --create-home studentcc \
    && mkdir -p /app /data \
    && chown studentcc:studentcc /app /data
WORKDIR /app

COPY requirements.txt requirements-production.txt ./
RUN pip install --no-cache-dir -r requirements-production.txt
COPY --chown=studentcc:studentcc studentcc_statistics ./studentcc_statistics

USER studentcc
EXPOSE 8766
VOLUME ["/data"]
CMD ["python", "-m", "studentcc_statistics", "--host", "0.0.0.0"]
