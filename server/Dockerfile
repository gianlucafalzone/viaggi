# La cassetta dei viaggi: solo Python, nessuna libreria da installare
FROM python:3.12-alpine
WORKDIR /app
COPY viaggi_server.py .
ENV VIAGGI_DATA=/data VIAGGI_PORT=8000 PYTHONUNBUFFERED=1
EXPOSE 8000
CMD ["python", "viaggi_server.py"]
