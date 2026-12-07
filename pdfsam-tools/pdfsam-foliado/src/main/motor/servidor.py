# -*- coding: utf-8 -*-
"""
servidor.py
Puente entre el programa (Java) y el motor de PDF (motor_pdf.py y lectura_voz.py).

El programa arranca este archivo con Python y le manda pedidos, uno por línea, en JSON:
    {"id": 1, "fn": "motor_pdf.comprimir", "args": {"ruta": "...", "salida": "...", "nivel": "media"}}
y recibe, también una línea JSON por mensaje:
    {"id": 1, "avance": [hechos, total, "texto"]}      (mientras trabaja)
    {"id": 1, "ok": resultado}                          (terminó bien)
    {"id": 1, "error": "mensaje", "tipo": "ErrorProtegido"}  (falló)

Cada pedido corre en su propio hilo, así "Leer en voz alta" puede pausar mientras lee.
Para cancelar un trabajo largo, el programa cierra este proceso (no queda nada a medias porque
todo se guarda primero en archivos temporales).
"""

import inspect
import io
import json
import os
import sys
import threading
import traceback

AQUI = os.path.dirname(os.path.abspath(__file__))
if AQUI not in sys.path:
    sys.path.insert(0, AQUI)

# en Windows, las DLL de pywin32 (para Word/Excel y las voces) dentro del Python que viene con el programa
for sub in ("pywin32_system32", os.path.join("Lib", "site-packages", "pywin32_system32"),
            os.path.join("site-packages", "pywin32_system32")):
    d = os.path.join(os.path.dirname(sys.executable), sub)
    if os.path.isdir(d):
        try:
            os.add_dll_directory(d)
        except (AttributeError, OSError):
            pass
        os.environ["PATH"] = d + os.pathsep + os.environ.get("PATH", "")

# pywin32 también necesita sus carpetas en la lista de búsqueda (en el Python que viene con el programa los
# archivos .pth no se leen solos)
_SITE = os.path.join(os.path.dirname(sys.executable), "Lib", "site-packages")
for sub in ("win32", os.path.join("win32", "lib"), "Pythonwin"):
    d = os.path.join(_SITE, sub)
    if os.path.isdir(d) and d not in sys.path:
        sys.path.append(d)

# los idiomas del OCR van junto al motor
_TESS = os.path.join(AQUI, "tesseract", "tessdata")
if os.path.isdir(_TESS) and not os.environ.get("TESSDATA_PREFIX"):
    os.environ["TESSDATA_PREFIX"] = _TESS

# la salida "de verdad" es solo para los mensajes; lo que impriman las librerías va al registro de errores
_SALIDA = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", newline="\n", line_buffering=True)
sys.stdout = sys.stderr
_CANDADO = threading.Lock()

_MODULOS = {}


def _modulo(nombre):
    if nombre not in _MODULOS:
        if nombre == "motor_pdf":
            import motor_pdf as m
        elif nombre == "lectura_voz":
            import lectura_voz as m
        elif nombre == "ayudas":
            m = sys.modules[__name__]
        else:
            raise ValueError("Módulo desconocido: " + nombre)
        _MODULOS[nombre] = m
    return _MODULOS[nombre]


def _convertir(v):
    """Deja el resultado en algo que JSON entiende."""
    if v is None or isinstance(v, (bool, int, float, str)):
        return v
    if isinstance(v, dict):
        return {str(k): _convertir(x) for k, x in v.items()}
    if isinstance(v, (list, tuple, set, frozenset)):
        return [_convertir(x) for x in v]
    if isinstance(v, bytes):
        return v.decode("latin-1")
    try:
        import pymupdf
        if isinstance(v, pymupdf.Rect):
            return [v.x0, v.y0, v.x1, v.y1]
    except Exception:
        pass
    return str(v)


def _enviar(mensaje):
    linea = json.dumps(_convertir(mensaje), ensure_ascii=False)
    with _CANDADO:
        _SALIDA.write(linea + "\n")
        _SALIDA.flush()


def _avance(ident):
    ultimo = [0.0]

    def f(*a):
        import time
        hechos = a[0] if len(a) > 0 else 0
        total = a[1] if len(a) > 1 else 0
        texto = a[2] if len(a) > 2 else ""
        ahora = time.time()
        if ahora - ultimo[0] < 0.08 and (not total or hechos < total):
            return
        ultimo[0] = ahora
        _enviar({"id": ident, "avance": [hechos, total, texto or ""]})
    return f


def _atender(pedido):
    ident = pedido.get("id")
    try:
        nombre = pedido["fn"]
        mod, _, fn = nombre.rpartition(".")
        modulo = _modulo(mod or "motor_pdf")
        funcion = getattr(modulo, fn)
        args = dict(pedido.get("args") or {})
        pos = list(pedido.get("pos") or [])
        try:
            firma = inspect.signature(funcion).parameters
        except (TypeError, ValueError):
            firma = {}
        if "progreso" in firma and "progreso" not in args:
            args["progreso"] = _avance(ident)
        if "_id" in firma:
            args["_id"] = ident
        if "cancelar" in firma and "cancelar" not in args:
            args["cancelar"] = threading.Event()
        mp = _MODULOS.get("motor_pdf")
        if mp is None and mod in ("", "motor_pdf"):
            mp = _modulo("motor_pdf")
        if mp is not None:
            mp.poner_avance(_avance(ident))
        r = funcion(*pos, **args)
        _enviar({"id": ident, "ok": r})
    except BaseException as e:  # noqa: B036 - todo error se le cuenta al programa
        traceback.print_exc()
        mensaje = str(e) or e.__class__.__name__
        _enviar({"id": ident, "error": mensaje, "tipo": e.__class__.__name__})


# ------------------------------------------------------------------ ayudas
# Trabajos de varios pasos que el programa pide de una vez.

def hola():
    """Para saber que el motor arrancó y qué puede hacer."""
    import motor_pdf
    r = {"version": sys.version.split()[0], "ocr": motor_pdf.ocr_disponible()}
    for nombre in ("pikepdf", "PIL", "docx", "openpyxl", "pdfplumber", "lameenc", "pyttsx3", "win32com"):
        try:
            __import__(nombre)
            r[nombre] = True
        except Exception:
            r[nombre] = False
    return r


def comprimir_y_medir(ruta, salida, nivel="media", clave=None, progreso=None, cancelar=None):
    import motor_pdf
    antes = os.path.getsize(ruta)
    motor_pdf.comprimir(ruta, salida, nivel, clave, progreso, cancelar)
    return [salida, antes, os.path.getsize(salida)]


def comprimir_hasta(ruta, salida, objetivo, clave=None, progreso=None, cancelar=None):
    """Prueba de menos a más compresión hasta que pese 'objetivo' bytes o menos.
    Devuelve [salida, antes, después, nivel usado, si se logró]."""
    import shutil
    import motor_pdf
    antes = os.path.getsize(ruta)
    if antes <= objetivo:
        shutil.copyfile(ruta, salida)
        return [salida, antes, antes, "ninguno", True]
    mejor = None
    niveles = ["baja", "media", "alta"]
    for k, nivel in enumerate(niveles):
        tmp = salida + ".nivel_" + nivel
        sub = (lambda h, t, txt="", k=k: progreso(k * 1000 + int(h * 1000 / max(1, t)), 3000,
                                                    "Nivel " + nivel + ": " + (txt or ""))) if progreso else None
        motor_pdf.comprimir(ruta, tmp, nivel, clave, sub, cancelar)
        peso = os.path.getsize(tmp)
        if mejor is None or peso < mejor[1]:
            if mejor is not None:
                os.remove(mejor[0])
            mejor = (tmp, peso, nivel)
        else:
            os.remove(tmp)
        if peso <= objetivo:
            break
    os.replace(mejor[0], salida)
    return [salida, antes, mejor[1], mejor[2], mejor[1] <= objetivo]


def pdf_a_imagenes_zip(ruta, salida, formato="jpg", dpi=150, paginas_texto="", clave=None, progreso=None):
    import shutil
    import motor_pdf
    doc = motor_pdf.abrir(ruta, clave)
    total = doc.page_count
    doc.close()
    paginas = motor_pdf.lista_paginas(paginas_texto, total)
    tmp = motor_pdf.carpeta_temporal(salida)
    try:
        imagenes = motor_pdf.pdf_a_imagenes(ruta, tmp, formato, int(dpi), paginas, clave=clave)
        motor_pdf.empaquetar_zip(imagenes, salida, progreso)
        return [salida, len(imagenes)]
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def pdf_a_word_hojas(ruta, salida, clave=None, modo="rapido", paginas_texto="", progreso=None, cancelar=None):
    import motor_pdf
    paginas = None
    if (paginas_texto or "").strip():
        d = motor_pdf.abrir(ruta, clave)
        total = d.page_count
        d.close()
        paginas = motor_pdf.lista_paginas(paginas_texto, total)
    return motor_pdf.pdf_a_word(ruta, salida, clave, modo, paginas, progreso, cancelar)


def ocr_o_texto(ruta, salida, modo="pdf", idiomas="spa+eng", clave=None, progreso=None, cancelar=None):
    import motor_pdf
    prog = (lambda a, b: progreso(a, b, "Leyendo hoja {} de {}".format(a, b))) if progreso else None
    if modo == "txt":
        return motor_pdf.extraer_texto(ruta, salida, True, idiomas, clave, prog)
    return motor_pdf.ocr(ruta, salida, idiomas, progreso=prog, cancelar=cancelar, clave=clave)


def lista_paginas_ok(texto, total):
    """Revisa '1-3, 5': devuelve los índices o el error en palabras."""
    import motor_pdf
    return motor_pdf.lista_paginas(texto, int(total))


# ----- Recortar márgenes
def margenes_todas(ruta, clave=None, progreso=None):
    """Para cada hoja, la zona con contenido (sin bordes blancos), en puntos como se ve la hoja."""
    import motor_pdf
    doc = motor_pdf.abrir(ruta, clave)
    try:
        r = []
        for i in range(doc.page_count):
            if progreso and i % 3 == 0:
                progreso(i, doc.page_count, "Hoja {} de {}".format(i + 1, doc.page_count))
            q = motor_pdf.margenes_auto(doc, i)
            r.append([q.x0, q.y0, q.x1, q.y1])
        return r
    finally:
        doc.close()


def recortar_lista(ruta, salida, lista, clave=None):
    """lista: [[hoja, x0, y0, x1, y1], ...] (hoja desde 0)."""
    import motor_pdf
    recortes = {int(x[0]): tuple(float(v) for v in x[1:5]) for x in lista}
    return motor_pdf.recortar(ruta, salida, recortes, clave=clave)


# ----- Editar y anotar
def contar_texto(ruta, buscar, pag=None, clave=None):
    """Cuántas veces aparece 'buscar' (en la hoja pag, o en todas)."""
    import motor_pdf
    doc = motor_pdf.abrir(ruta, clave)
    try:
        hojas = [int(pag)] if pag is not None else range(doc.page_count)
        return sum(len(doc[i].search_for(buscar)) for i in hojas)
    finally:
        doc.close()


def anotar_lista(ruta, salida, anotaciones, clave=None):
    """Como motor_pdf.anotar, pero con los números y colores que llegan del programa."""
    import motor_pdf
    lista = []
    for a in anotaciones:
        a = dict(a)
        if a.get("pag") is not None:
            a["pag"] = int(a["pag"])
        if a.get("color") is not None:
            a["color"] = tuple(float(v) for v in a["color"])
        if a.get("rect") is not None:
            a["rect"] = tuple(float(v) for v in a["rect"])
        if a.get("punto") is not None:
            a["punto"] = tuple(float(v) for v in a["punto"])
        lista.append(a)
    return motor_pdf.anotar(ruta, salida, lista, clave)


# ----- Llenar formularios
def llenar_lista(ruta, salida, valores, aplanar=False, clave=None):
    """valores: [[xref, valor], ...]."""
    import motor_pdf
    return motor_pdf.llenar_formulario(ruta, salida, {int(x[0]): x[1] for x in valores}, bool(aplanar), clave)


# ----- Separar por texto
def separar_zip(ruta, salida_zip, plan, clave=None, progreso=None):
    """Guarda cada grupo del plan ([[nombre, [hojas]], ...]) y los mete en un ZIP. Devuelve [zip, cuántos]."""
    import shutil
    import motor_pdf
    tmp = motor_pdf.carpeta_temporal(salida_zip)
    try:
        archivos = motor_pdf.separar_por_texto(ruta, tmp, [(g[0], [int(i) for i in g[1]]) for g in plan], clave)
        motor_pdf.empaquetar_zip(archivos, salida_zip, progreso)
        return [salida_zip, len(archivos)]
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def separar_lote(ruta, salida_zip, buscar, es_patron=False, usar_ocr=False, clave=None):
    import motor_pdf
    plan = motor_pdf.planificar_separacion(ruta, buscar, bool(es_patron), clave, bool(usar_ocr))
    return separar_zip(ruta, salida_zip, plan, clave)


# ----- Comparar
def comparar(ruta_a, ruta_b, clave_a=None, clave_b=None, progreso=None, cancelar=None):
    """Compara y deja los datos completos en un archivo temporal (para el informe y el Excel).
    Devuelve {"datos": lo que se muestra, "archivo": dónde quedaron los datos}."""
    import pickle
    import tempfile
    import motor_pdf
    datos = motor_pdf.comparar_datos(ruta_a, ruta_b, clave_a, clave_b, progreso, cancelar)
    fd, archivo = tempfile.mkstemp(prefix="motorpdf_comparar_", suffix=".dat")
    with os.fdopen(fd, "wb") as f:
        pickle.dump(datos, f)
    return {"datos": datos, "archivo": archivo,
            "nombres_tipo": motor_pdf.NOMBRES_TIPO, "nombres_dato": motor_pdf.NOMBRES_DATO}


def _datos_comparacion(archivo):
    import pickle
    with open(archivo, "rb") as f:
        return pickle.load(f)


def informe_comparacion(archivo, salida, clave_a=None, clave_b=None, solo_cambios=False, progreso=None):
    import motor_pdf
    return motor_pdf.informe_comparacion(_datos_comparacion(archivo), salida, clave_a, clave_b, bool(solo_cambios),
                                         None, progreso)


def excel_comparacion(archivo, salida):
    import motor_pdf
    return motor_pdf.excel_comparacion(_datos_comparacion(archivo), salida)


# ----- Imagen a PDF y Escanear fotos
def miniatura_imagen(ruta, rot=0, ancho=240, escanear=False, modo="gris", recorte=True):
    """Una miniatura PNG de la foto (girada y, si se pide, como quedará escaneada). Devuelve la ruta del PNG."""
    import tempfile
    from PIL import Image, ImageOps
    import motor_pdf
    img = ImageOps.exif_transpose(Image.open(ruta))
    if rot:
        img = img.rotate(-int(rot), expand=True)
    escala = float(ancho) * 2 / max(1, max(img.size))
    if escala < 1:
        img = img.resize((max(1, int(img.width * escala)), max(1, int(img.height * escala))))
    if escanear:
        if recorte:
            caja = motor_pdf.recorte_documento(img.convert("RGB"))
            if caja:
                img = img.crop(caja)
        img = motor_pdf._aplicar_modo(img, modo)
    w, h = img.size
    img = img.convert("RGB").resize((int(ancho), max(1, int(int(ancho) * h / max(1, w)))))
    fd, destino = tempfile.mkstemp(prefix="motorpdf_mini_", suffix=".png")
    os.close(fd)
    img.save(destino)
    return destino


def crear_pdf_imagenes(items, salida, tamano="carta", margen=20, modo="color", escanear=False, recorte=True,
                       progreso=None):
    """items: [{"src": ruta, "rot": grados}]. Las giradas se guardan como copia ya girada (como en la pantalla de
    origen) y después se arma el PDF con imagenes_a_pdf o escanear_a_pdf."""
    import shutil
    import tempfile
    from PIL import Image, ImageOps
    import motor_pdf
    temp = tempfile.mkdtemp(prefix="motorpdf_img_")
    try:
        rutas = []
        for k, it in enumerate(items):
            if int(it.get("rot") or 0) % 360:
                img = ImageOps.exif_transpose(Image.open(it["src"])).rotate(-int(it["rot"]), expand=True)
                destino = os.path.join(temp, "girada_%d.png" % k)
                img.save(destino)
                rutas.append(destino)
            else:
                rutas.append(it["src"])
        if escanear:
            return motor_pdf.escanear_a_pdf(rutas, salida, modo, bool(recorte), tamano)
        return motor_pdf.imagenes_a_pdf(rutas, salida, tamano, int(margen), modo)
    finally:
        shutil.rmtree(temp, ignore_errors=True)


def imagen_valida(ruta):
    from PIL import Image
    try:
        with Image.open(ruta) as im:
            im.verify()
        return True
    except Exception:
        return False


# ----- Leer en voz alta: un solo lector por motor (se pausa/reanuda/detiene con otros pedidos)
_LECTOR = {"obj": None}
_DOCS = {}


def _doc_voz(ruta, clave=None):
    import motor_pdf
    if ruta not in _DOCS:
        _DOCS.clear()
        _DOCS[ruta] = motor_pdf.abrir(ruta, clave)
    return _DOCS[ruta]


def voces():
    """[[id, nombre, 'es'|'en'], ...] de las voces de Windows ([] si no hay)."""
    import lectura_voz
    try:
        return lectura_voz.listar_voces()
    except Exception:
        return []


def voz_preparar(ruta, clave=None):
    import lectura_voz
    doc = _doc_voz(ruta, clave)
    return {"total": doc.page_count, "idioma_doc": lectura_voz.idioma_del_documento(doc)}


def voz_trozos(ruta, paginas, quitar_encabezados=True, idioma_doc="es", idioma_fijo=None, clave=None):
    """[[página, {"texto", "rect", "idioma"}], ...] de esas páginas."""
    import lectura_voz
    doc = _doc_voz(ruta, clave)
    r = []
    for n in paginas:
        for tr in lectura_voz.trozos_de_pagina(doc, int(n), bool(quitar_encabezados), idioma_doc):
            if idioma_fijo:
                tr["idioma"] = idioma_fijo
            r.append([int(n), tr])
    return r


def voz_leer(trozos, voces_lista, preferida=None, velocidad=1.0, desde=0, _id=None):
    """Lee los trozos; mientras lee avisa cuál suena ({"avance": i}). Termina al acabar o al detener."""
    import lectura_voz
    lector = _LECTOR.get("obj")
    if lector is None:
        lector = lectura_voz.Lector()
        _LECTOR["obj"] = lector
    lector.voz_preferida = dict(preferida or {})
    lector.iniciar(list(trozos), int(desde), [tuple(v) for v in voces_lista], float(velocidad))
    cola = lector.mensajes
    while True:
        tipo, dato = cola.get()
        if tipo == "avance":
            _enviar({"id": _id, "aviso": {"avance": dato}})
        elif tipo == "fin":
            return "fin"
        elif tipo == "error":
            raise RuntimeError("No se pudo leer en voz alta. " + str(dato))


def voz_pausar():
    if _LECTOR.get("obj"):
        _LECTOR["obj"].pausar()
    return True


def voz_reanudar():
    if _LECTOR.get("obj"):
        _LECTOR["obj"].reanudar()
    return True


def voz_detener():
    if _LECTOR.get("obj"):
        _LECTOR["obj"].detener()
    return True


def voz_probar(texto, voz_id=None, velocidad=1.0):
    import lectura_voz
    lectura_voz.decir(texto, voz_id, float(velocidad))
    return True


def voz_mp3(grupos, carpeta, nombre_base, voces_lista, velocidad=1.0, preferida=None, un_solo=True, progreso=None,
            cancelar=None):
    import lectura_voz
    g = [(int(n), list(t)) for n, t in grupos]
    return lectura_voz.guardar_mp3(g, carpeta, nombre_base, [tuple(v) for v in voces_lista], float(velocidad),
                                   dict(preferida or {}), bool(un_solo), progreso, cancelar)


def _main():
    for linea in sys.stdin.buffer:
        linea = linea.decode("utf-8", "replace").strip()
        if not linea:
            continue
        try:
            pedido = json.loads(linea)
        except ValueError:
            _enviar({"id": None, "error": "Pedido mal escrito", "tipo": "ValueError"})
            continue
        if pedido.get("fn") == "salir":
            break
        h = threading.Thread(target=_atender, args=(pedido,), daemon=True)
        _HILOS.append(h)
        h.start()
    # el programa ya no manda más: se espera a que terminen los trabajos que quedan y se cierra
    for h in _HILOS:
        h.join()
    os._exit(0)


_HILOS = []


if __name__ == "__main__":
    _main()
