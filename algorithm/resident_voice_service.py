"""Loopback-only CPU recognition. PCM and intermediate transcripts are held in memory."""
import argparse
import json
import re
from pathlib import Path
from threading import Lock

import numpy as np
import uvicorn
from fastapi import FastAPI, HTTPException, Request
from starlette.concurrency import run_in_threadpool


def wake_phrase(text):
    words = re.sub(r"[\W\s]", "", text)
    return bool(re.fullmatch(r"(?:小[夕西希溪惜嘻]){2}", words))


def app_for(asr_path, kws_path=None, vosk=False):
    app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
    busy = Lock()
    spotter = None
    if vosk:
        from vosk import Model, KaldiRecognizer, SetLogLevel
        SetLogLevel(-1)
        model = Model(str(asr_path))
        def recognize(pcm, wake):
            engine = KaldiRecognizer(model, 16000)
            part = json.loads(engine.Result()).get("text","") if engine.AcceptWaveform(pcm) else ""
            text = (part+json.loads(engine.FinalResult()).get("text", "")).replace(" ", "")
            return {"woke": wake_phrase(text)} if wake else {"text": text}
    else:
        import sherpa_onnx as sherpa
        recognizer = sherpa.OnlineRecognizer.from_transducer(
            str(asr_path/"tokens.txt"), str(asr_path/"encoder-epoch-99-avg-1.int8.onnx"),
            str(asr_path/"decoder-epoch-99-avg-1.onnx"), str(asr_path/"joiner-epoch-99-avg-1.int8.onnx"),
            num_threads=2, provider="cpu", enable_endpoint_detection=False,
        )
        if kws_path:
            files = {part:str(kws_path/(part+"-epoch-99-avg-1-chunk-16-left-64.int8.onnx"))
                     for part in ("encoder","decoder","joiner")}
            spotter = sherpa.KeywordSpotter(tokens=str(kws_path/"tokens.txt"), keywords_file=str(kws_path/"keywords-xiaoxi.txt"),
                                            num_threads=1, provider="cpu", **files)
        def recognize(pcm, wake):
            samples = np.frombuffer(pcm,dtype="<i2").astype(np.float32)/32768
            engine = spotter if wake and spotter else recognizer
            stream = engine.create_stream()
            stream.accept_waveform(16000, samples)
            stream.accept_waveform(16000,np.zeros(8000,dtype=np.float32))
            stream.input_finished()
            while engine.is_ready(stream):
                engine.decode_stream(stream)
                if wake and spotter and engine.get_result(stream):
                    return {"woke": True}
            text = engine.get_result(stream).strip()
            return {"woke": wake_phrase(text)} if wake else {"text":text}

    @app.get("/health")
    def health():
        return {"ready":True,"wake":"kws" if spotter else "asr"}

    @app.post("/{mode}")
    async def run(mode: str, request: Request):
        if mode not in {"wake","speech"} or request.headers.get("content-type") != "application/octet-stream":
            raise HTTPException(400)
        data = bytearray()
        async for chunk in request.stream():
            data.extend(chunk)
            if len(data)>256000: raise HTTPException(413)
        if len(data)<3200 or len(data)%2: raise HTTPException(400)
        if not busy.acquire(blocking=False): raise HTTPException(429)
        try:
            return await run_in_threadpool(recognize,bytes(data),mode=="wake")
        finally:
            busy.release()
    return app


if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--asr",type=Path,required=True)
    parser.add_argument("--kws",type=Path)
    parser.add_argument("--vosk",action="store_true")
    parser.add_argument("--port",type=int,default=8002)
    args=parser.parse_args()
    uvicorn.run(app_for(args.asr,args.kws,args.vosk),host="127.0.0.1",port=args.port,access_log=False)
