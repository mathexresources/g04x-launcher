FROM python:3.12-alpine
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY server.py .
ENV PORT=8640 DATA_DIR=/data
VOLUME /data
EXPOSE 8640
CMD ["python", "-u", "server.py"]
