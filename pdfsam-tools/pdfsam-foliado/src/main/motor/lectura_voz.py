# -*- coding: utf-8 -*-
"""
lectura_voz.py
Motor de "Leer en voz alta" y "Guardar como MP3" del motor de PDF.

- Saca el texto de cada hoja en trozos cortos (frases), con su posición en la hoja,
  para poder marcar en amarillo lo que suena.
- Quita encabezados, pies de página y números de página (si el usuario no lo pide).
- Detecta si cada trozo está en español o en inglés (si no, usa el idioma elegido).
- Habla con las voces que trae Windows (SAPI5, por medio de pyttsx3). Sin internet.
- Guarda el audio en MP3 (con lameenc), en un solo archivo o uno por página.

Las librerías de voz (pyttsx3, lameenc) se cargan solo cuando se usan, para que el
programa abra aunque falten.
"""

import os
import queue
import re
import tempfile
import threading
import time
import wave

VELOCIDADES = [("Lenta", 0.8), ("Normal", 1.0), ("Rápida", 1.25)]
PALABRAS_ES = {"de", "la", "que", "el", "en", "y", "los", "las", "por", "con", "para", "una", "del", "se", "es"}
PALABRAS_EN = {"the", "and", "of", "to", "is", "in", "that", "for", "with", "are", "this", "be", "on", "it", "by"}
MAX_TROZO = 160          # caracteres por trozo: así una pausa tarda poco en aplicarse
VELOCIDAD_BASE = 180     # palabras por minuto con velocidad normal


# ----------------------------------------------------------------- texto de la hoja
def detectar_idioma(texto, por_defecto="es"):
    palabras = re.findall(r"[a-záéíóúñü]+", texto.lower())
    es = sum(1 for p in palabras if p in PALABRAS_ES)
    en = sum(1 for p in palabras if p in PALABRAS_EN)
    if es == en == 0:
        return por_defecto
    if en > es * 1.2:
        return "en"
    if es > en * 1.2:
        return "es"
    return por_defecto


def _bloques(doc, indice, quitar_encabezados=True):
    pagina = doc[indice]
    alto = pagina.rect.height
    salida = []
    for b in pagina.get_text("blocks", sort=True):
        x0, y0, x1, y1, texto, _, tipo = b[:7]
        if tipo != 0:
            continue
        texto = " ".join(texto.split())
        if not texto:
            continue
        if quitar_encabezados:
            if y1 < alto * 0.07 or y0 > alto * 0.93:
                continue
            if re.fullmatch(r"[\divxlcdmIVXLCDM\s./\-–of]{1,14}", texto):
                continue
        salida.append((texto, (x0, y0, x1, y1)))
    return salida


def trozos_de_pagina(doc, indice, quitar_encabezados=True, idioma_doc="es"):
    """Lista de trozos de la hoja: {'texto', 'rect', 'idioma'}. Vacía si la hoja no tiene texto."""
    # cada bloque se parte en trozos cortos; el idioma se decide por trozo
    salida = []
    for texto, rect in _bloques(doc, indice, quitar_encabezados):
        frases = [f.strip() for f in re.split(r"(?<=[.!?;:])\s+", texto) if f.strip()]
        actual = ""
        partes = []
        for f in frases:
            if actual and len(actual) + len(f) + 1 > MAX_TROZO:
                partes.append(actual)
                actual = f
            else:
                actual = (actual + " " + f).strip()
        if actual:
            partes.append(actual)
        for p in partes:
            idioma = detectar_idioma(p, idioma_doc) if len(p) >= 40 else idioma_doc
            salida.append({"texto": p, "rect": rect, "idioma": idioma})
    return salida


def hay_texto(doc, indice):
    return len(doc[indice].get_text("text").strip()) > 15


def idioma_del_documento(doc, paginas=3):
    muestra = []
    for i in range(min(paginas, doc.page_count)):
        muestra.append(doc[i].get_text("text"))
    return detectar_idioma(" ".join(muestra))


# ----------------------------------------------------------------- voces de Windows
def _com_iniciar():
    """Windows: cada hilo que usa la voz necesita iniciar COM. En otros sistemas no hace nada."""
    try:
        import pythoncom
        pythoncom.CoInitialize()
    except Exception:
        pass


def decir(texto, voz_id=None, velocidad=1.0):
    """Lee una frase de prueba en un hilo aparte (no congela la pantalla)."""
    def hablar():
        _com_iniciar()
        try:
            import pyttsx3
            motor = pyttsx3.init()
        except Exception:
            return
        try:
            motor.setProperty("rate", int(VELOCIDAD_BASE * velocidad))
            if voz_id:
                motor.setProperty("voice", voz_id)
            motor.say(texto)
            motor.runAndWait()
        finally:
            try:
                motor.stop()
            except Exception:
                pass
    threading.Thread(target=hablar, daemon=True).start()


def _idioma_de_voz(voz):
    """'es' o 'en' según la voz. Usa el código de idioma de Windows; si no, el nombre."""
    for codigo in getattr(voz, "languages", []) or []:
        try:
            primario = int(str(codigo), 16) & 0x3FF
            if primario == 0x0A:
                return "es"
            if primario == 0x09:
                return "en"
        except ValueError:
            pass
    nombre = (getattr(voz, "name", "") or "").lower()
    if "spanish" in nombre or "español" in nombre or "espanol" in nombre:
        return "es"
    if "english" in nombre or "inglés" in nombre:
        return "en"
    return None


def listar_voces():
    """[(id, nombre, 'es'|'en')] de las voces instaladas en Windows."""
    import pyttsx3
    motor = pyttsx3.init()
    try:
        salida = []
        for v in motor.getProperty("voices"):
            idioma = _idioma_de_voz(v)
            if idioma:
                salida.append((v.id, v.name, idioma))
        return salida
    finally:
        try:
            motor.stop()
        except Exception:
            pass


def voz_para(voces, idioma, preferida=None):
    """Id de voz para ese idioma. Usa la preferida si es de ese idioma."""
    if preferida and any(v[0] == preferida and v[2] == idioma for v in voces):
        return preferida
    for v in voces:
        if v[2] == idioma:
            return v[0]
    return voces[0][0] if voces else None


# ----------------------------------------------------------------- hablar
class Lector:
    """Lee una lista de trozos en un hilo aparte. Cada lectura tiene su propia cola
    ('mensajes') y sus propios eventos, así una lectura vieja nunca afecta a la nueva.
    Mensajes: ("avance", i) | ("fin", None) | ("error", texto)."""

    def __init__(self):
        self.mensajes = queue.Queue()
        self.voces = []
        self.voz_preferida = {}            # {'es': id, 'en': id}
        self._sesion = None

    def activo(self):
        return self._sesion is not None and self._sesion["hilo"].is_alive()

    def pausado(self):
        return self._sesion is not None and self._sesion["pausa"].is_set()

    def iniciar(self, trozos, desde=0, voces=None, velocidad=1.0):
        self.detener()
        sesion = {
            "trozos": trozos, "voces": list(voces or []), "velocidad": velocidad,
            "preferida": dict(self.voz_preferida), "cola": queue.Queue(),
            "parar": threading.Event(), "pausa": threading.Event(), "motor": None,
        }
        sesion["hilo"] = threading.Thread(target=self._correr, args=(sesion, desde), daemon=True)
        self._sesion = sesion
        self.mensajes = sesion["cola"]
        sesion["hilo"].start()

    def pausar(self):
        if self._sesion:
            self._sesion["pausa"].set()
            self._para_motor(self._sesion)

    def reanudar(self):
        if self._sesion:
            self._sesion["pausa"].clear()

    def detener(self):
        if self._sesion:
            self._sesion["parar"].set()
            self._sesion["pausa"].clear()
            self._para_motor(self._sesion)

    @staticmethod
    def _para_motor(sesion):
        m = sesion.get("motor")
        if m is not None:
            try:
                m.stop()
            except Exception:
                pass

    def _correr(self, sesion, desde):
        _com_iniciar()
        cola = sesion["cola"]
        try:
            import pyttsx3
            motor = pyttsx3.init()
        except Exception as e:
            cola.put(("error", str(e)))
            return
        sesion["motor"] = motor
        try:
            motor.setProperty("rate", int(VELOCIDAD_BASE * sesion["velocidad"]))
            trozos = sesion["trozos"]
            i = desde
            while i < len(trozos) and not sesion["parar"].is_set():
                while sesion["pausa"].is_set() and not sesion["parar"].is_set():
                    time.sleep(0.1)
                if sesion["parar"].is_set():
                    break
                trozo = trozos[i]
                cola.put(("avance", i))
                voz = voz_para(sesion["voces"], trozo["idioma"], sesion["preferida"].get(trozo["idioma"]))
                if voz:
                    motor.setProperty("voice", voz)
                motor.say(trozo["texto"])
                motor.runAndWait()
                i += 1
            cola.put(("fin", None))
        except Exception as e:
            cola.put(("error", str(e)))
        finally:
            try:
                motor.stop()
            except Exception:
                pass
            sesion["motor"] = None


def _escribir_mp3(ruta_mp3, bloques_wav, enc_bitrate=96):
    """Une varios WAV (misma voz y formato) en un solo MP3, sin cargar todo en memoria."""
    import lameenc
    enc = None
    try:
        for ruta_wav in bloques_wav:
            with wave.open(ruta_wav, "rb") as w:
                if w.getsampwidth() != 2:
                    raise ValueError("Formato de audio no compatible (se esperaba 16 bits)")
                if enc is None:
                    enc = lameenc.Encoder()
                    enc.set_bit_rate(enc_bitrate)
                    enc.set_in_sample_rate(w.getframerate())
                    enc.set_channels(w.getnchannels())
                    enc.set_quality(2)
                    salida = open(ruta_mp3, "wb")
                datos = w.readframes(w.getnframes())
            salida.write(enc.encode(datos))
        if enc is None:
            raise ValueError("No hay audio para guardar")
        salida.write(enc.flush())
    finally:
        if enc is not None:
            salida.close()


def guardar_mp3(grupos, carpeta, nombre_base, voces, velocidad=1.0, preferida=None,
                un_solo=False, progreso=None, cancelar=None):
    """grupos: [(numero_pagina, [trozos])]. Si un_solo es True, todo va en un MP3;
    si no, un MP3 por página con el número de página en el nombre.
    Devuelve la lista de archivos creados."""
    import pyttsx3
    _com_iniciar()
    creados = []
    tmp = tempfile.mkdtemp(prefix="motorpdf_voz_")
    motor = pyttsx3.init()
    try:
        motor.setProperty("rate", int(VELOCIDAD_BASE * velocidad))
        total = sum(len(t) for _, t in grupos) or 1
        hechos = 0
        todos_wav = []
        for numero, trozos in grupos:
            wavs = []
            for k, trozo in enumerate(trozos):
                if cancelar is not None and cancelar.is_set():
                    raise RuntimeError("cancelado")
                voz = voz_para(voces, trozo["idioma"], preferida.get(trozo["idioma"]) if preferida else None)
                if voz:
                    motor.setProperty("voice", voz)
                ruta = os.path.join(tmp, f"{numero}_{k}.wav")
                motor.save_to_file(trozo["texto"], ruta)
                motor.runAndWait()
                if os.path.exists(ruta):
                    wavs.append(ruta)
                hechos += 1
                if progreso:
                    progreso(hechos, total, f"Página {numero + 1}")
            if un_solo:
                todos_wav += wavs
            elif wavs:
                ruta_mp3 = os.path.join(carpeta, f"{nombre_base} - Página {numero + 1:03d}.mp3")
                _escribir_mp3(ruta_mp3, wavs)
                creados.append(ruta_mp3)
        if un_solo and todos_wav:
            ruta_mp3 = os.path.join(carpeta, f"{nombre_base}.mp3")
            _escribir_mp3(ruta_mp3, todos_wav)
            creados.append(ruta_mp3)
    finally:
        try:
            motor.stop()
        except Exception:
            pass
        for f in os.listdir(tmp):
            try:
                os.remove(os.path.join(tmp, f))
            except OSError:
                pass
        try:
            os.rmdir(tmp)
        except OSError:
            pass
    return creados


def paginas_del_modo(modo, actual, total):
    """'pagina' | 'desde' | 'todo' -> lista de números de página (0 = primera)."""
    if modo == "pagina":
        return [actual]
    if modo == "desde":
        return list(range(actual, total))
    return list(range(total))
