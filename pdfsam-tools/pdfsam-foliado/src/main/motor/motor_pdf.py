# -*- coding: utf-8 -*-
"""
motor_pdf.py
Todo el trabajo con los PDF (sin pantallas). Cada función recibe archivos
y devuelve el resultado; las pantallas solo llaman a estas funciones.

Si un PDF tiene contraseña para abrirlo, se lanza ErrorProtegido.
Si un PDF está dañado y no se puede leer, se lanza ErrorDanado.
"""

import difflib
import io
import os
import re
import shutil
import subprocess
import threading
import time
import tempfile

import pymupdf

pymupdf.TOOLS.mupdf_display_errors(False)


# ----------------------------------------------------------------- errores
class ErrorProtegido(Exception):
    """El PDF necesita contraseña para abrirse."""


class ErrorDanado(Exception):
    """El PDF está dañado y no se pudo leer."""


class Cancelado(Exception):
    """El usuario canceló el trabajo."""


# ----------------------------------------------------------------- avance
# La pantalla pone aquí (por hilo) a quién avisarle el avance. Así cualquier herramienta
# muestra "Hoja 35 de 120 · 29 %" sin cambiar cómo se llama cada función.
_hilo = threading.local()


def _paso(hechos, total, texto=""):
    f = getattr(_hilo, "progreso", None)
    if f is not None:
        try:
            f(hechos, total, texto)
        except Exception:
            pass


def poner_avance(funcion):
    """funcion(hechos, total, texto) o None para no avisar."""
    _hilo.progreso = funcion


# ----------------------------------------------------------------- básicos
def abrir(ruta, clave=None):
    """Abre un PDF. Si tiene clave de apertura y no se dio (o es incorrecta), lanza ErrorProtegido."""
    try:
        doc = pymupdf.open(ruta)
    except Exception as e:
        raise ErrorDanado(str(e))
    if doc.is_encrypted and doc.needs_pass:
        if not clave or not doc.authenticate(clave):
            doc.close()
            raise ErrorProtegido("El PDF tiene contraseña para abrirse.")
    if doc.page_count == 0:
        doc.close()
        raise ErrorDanado("El PDF no tiene hojas o está dañado.")
    return doc


def guardar(doc, salida, comprimir=False):
    """Guarda un documento en 'salida', creando la carpeta si hace falta.
    Por defecto NO vuelve a comprimir nada (las imágenes y letras quedan como venían):
    así guardar es casi inmediato y el peso es el mismo que el de las hojas originales.
    Para bajar el peso está la herramienta Comprimir."""
    carpeta = os.path.dirname(os.path.abspath(salida))
    os.makedirs(carpeta, exist_ok=True)
    tmp = salida + ".tmp_motorpdf"
    _paso(0, 0, "Guardando…")
    if comprimir:
        doc.save(tmp, garbage=3, deflate=True, deflate_images=True, deflate_fonts=True)
    else:
        doc.save(tmp, garbage=1)
    doc.close()
    os.replace(tmp, salida)
    return salida


def info(ruta, clave=None):
    """Datos rápidos de un PDF: hojas, peso, si tiene clave, título."""
    peso = os.path.getsize(ruta)
    try:
        doc = pymupdf.open(ruta)
    except Exception:
        return {"hojas": 0, "peso": peso, "protegido": False, "danado": True, "restringido": False}
    protegido = bool(doc.is_encrypted and doc.needs_pass)
    if protegido and clave:
        protegido = not doc.authenticate(clave)
    datos = {
        "hojas": doc.page_count if not protegido else 0,
        "peso": peso,
        "protegido": protegido,
        "restringido": bool((doc.metadata or {}).get("encryption")) and not protegido,
        "danado": False,
        "titulo": (doc.metadata or {}).get("title", "") if not protegido else "",
    }
    doc.close()
    return datos


def texto_peso(bytes_):
    """1536000 -> '1,5 MB' (con coma decimal)."""
    for unidad, tam in (("GB", 1024 ** 3), ("MB", 1024 ** 2), ("KB", 1024)):
        if bytes_ >= tam:
            return f"{bytes_ / tam:.1f} {unidad}".replace(".", ",")
    return f"{bytes_} B"


def nombre_base(ruta):
    return os.path.splitext(os.path.basename(ruta))[0]


def limpiar_nombre(texto):
    """Quita caracteres que Windows no acepta en nombres de archivo."""
    texto = re.sub(r'[\\/:*?"<>|\r\n\t]+', "_", str(texto)).strip(" .")
    return texto[:120] or "archivo"


def nombre_parte(base, numero, palabra="parte"):
    """Nombre de cada parte, con la palabra en el mismo estilo que el nombre del archivo:
    HOLA -> 'HOLA PARTE 1', hola -> 'hola parte 1', Hola o mezcla -> 'Hola Parte 1'."""
    letras = [c for c in base if c.isalpha()]
    if letras and all(c.isupper() for c in letras):
        palabra = palabra.upper()
    elif letras and all(c.islower() for c in letras):
        palabra = palabra.lower()
    else:
        palabra = palabra.capitalize()
    return f"{base} {palabra} {numero}"


def nombre_zip(base, palabra):
    """'HOLA' + 'partes' -> 'HOLA PARTES.zip' (misma regla de mayúsculas que las partes)."""
    return nombre_parte(base, "", palabra).strip() + ".zip"


def carpeta_temporal(cerca_de=None):
    """Carpeta temporal (en el mismo disco del destino si se puede, así es más rápido)."""
    if cerca_de:
        try:
            return tempfile.mkdtemp(prefix=".motorpdf_tmp_", dir=os.path.dirname(os.path.abspath(cerca_de)))
        except OSError:
            pass
    return tempfile.mkdtemp(prefix="motorpdf_tmp_")


def empaquetar_zip(archivos, ruta_zip, progreso=None):
    """Pone los archivos en un ZIP (sin carpetas adentro). Los PDF e imágenes ya vienen
    comprimidos, así que se guardan tal cual (rápido)."""
    import zipfile
    os.makedirs(os.path.dirname(os.path.abspath(ruta_zip)), exist_ok=True)
    tmp = ruta_zip + ".tmp_motorpdf"
    with zipfile.ZipFile(tmp, "w", allowZip64=True) as z:
        for k, a in enumerate(archivos):
            if progreso and k % 5 == 0:
                _avisar(progreso, k, len(archivos), "Armando el ZIP…")
            tipo = zipfile.ZIP_STORED if a.lower().endswith((".pdf", ".jpg", ".jpeg", ".png", ".zip")) \
                else zipfile.ZIP_DEFLATED
            z.write(a, os.path.basename(a), compress_type=tipo)
    os.replace(tmp, ruta_zip)
    return ruta_zip


def nombre_libre(ruta):
    """Si 'ruta' ya existe, devuelve 'ruta (2)', 'ruta (3)'..."""
    if not os.path.exists(ruta):
        return ruta
    base, ext = os.path.splitext(ruta)
    n = 2
    while os.path.exists(f"{base} ({n}){ext}"):
        n += 1
    return f"{base} ({n}){ext}"


def interpretar_rangos(texto, total):
    """'1-3, 5, 8-' -> [[0,1,2],[4],[7..total-1]]  (cada grupo es una parte).
    Lanza ValueError con un mensaje claro si algo no cuadra."""
    grupos = []
    for trozo in re.split(r"[;,]", texto or ""):
        trozo = trozo.strip()
        if not trozo:
            continue
        m = re.fullmatch(r"(\d*)\s*-\s*(\d*)", trozo)
        if m:
            a = int(m.group(1)) if m.group(1) else 1
            b = int(m.group(2)) if m.group(2) else total
        elif trozo.isdigit():
            a = b = int(trozo)
        else:
            raise ValueError(f"No entiendo '{trozo}'. Use números como 1-3, 5, 8-10.")
        if a < 1 or b > total or a > b:
            raise ValueError(f"El rango '{trozo}' no es válido: el PDF tiene {total} hojas.")
        grupos.append(list(range(a - 1, b)))
    if not grupos:
        raise ValueError("Escriba al menos un rango, por ejemplo: 1-3, 4-6")
    return grupos


def lista_paginas(texto, total):
    """'1-3, 5' -> [0,1,2,4]. Vacío = todas."""
    if not (texto or "").strip():
        return list(range(total))
    paginas = []
    for g in interpretar_rangos(texto, total):
        for p in g:
            if p not in paginas:
                paginas.append(p)
    return paginas


# ------------------------------------------------- copiar hojas (motor nuevo)
# Las hojas se copian con pikepdf: cada imagen y cada letra se guarda UNA sola vez
# aunque la usen cientos de hojas, y nada se vuelve a comprimir. Antes, cada hoja se
# llevaba su propia copia de las imágenes y letras compartidas y un PDF de 15 MB
# podía terminar pesando 150 MB.

def abrir_rapido(ruta, clave=None, unificar=True, progreso=None):
    """Abre un PDF para copiar hojas (pikepdf). Solo en memoria (el archivo no se toca):
    quita de cada hoja los recursos que no usa, y si el PDF trae letras o imágenes
    repetidas, hace que todas las hojas usen una sola copia."""
    import pikepdf
    try:
        pdf = pikepdf.open(ruta, password=clave or "")
    except pikepdf.PasswordError:
        raise ErrorProtegido("El PDF tiene contraseña para abrirse.")
    except Exception as e:
        raise ErrorDanado(str(e))
    if len(pdf.pages) == 0:
        pdf.close()
        raise ErrorDanado("El PDF no tiene hojas o está dañado.")
    # progreso(porcentaje 0..100), opcional: para la barra de "Cargando…"
    _limpiar_recursos(pdf, progreso=(lambda p: progreso(p * 0.6)) if progreso else None)
    if unificar:
        try:
            _unificar_repetidos(pdf, progreso=(lambda p: progreso(60 + p * 0.4)) if progreso else None)
        except Exception:
            pass
    if progreso:
        progreso(100)
    return pdf


def guardar_rapido(pdf, salida, progreso=None, avisar=True):
    """Guarda sin recomprimir nada (rápido aunque el PDF sea enorme).
    progreso(porcentaje) es opcional. Las hojas ya vienen limpias de abrir_rapido."""
    import pikepdf
    os.makedirs(os.path.dirname(os.path.abspath(salida)), exist_ok=True)
    tmp = salida + ".tmp_motorpdf"
    # Lo que ya viene comprimido (imágenes, letras) se copia tal cual, byte a byte.
    # Solo se comprime (sin pérdida) lo que venía sin comprimir, como el índice interno.
    opciones = dict(compress_streams=True, stream_decode_level=pikepdf.StreamDecodeLevel.none,
                    object_stream_mode=pikepdf.ObjectStreamMode.generate)
    if progreso:
        opciones["progress"] = progreso
    elif avisar and getattr(_hilo, "progreso", None) is not None:
        opciones["progress"] = lambda pct: _paso(pct, 100, "Guardando…")
    pdf.save(tmp, **opciones)
    pdf.close()
    os.replace(tmp, salida)
    return salida


def _toc(ruta, clave=None):
    """Marcadores del PDF: [[nivel, título, hoja(1..n)], ...] (vacío si no tiene)."""
    try:
        d = abrir(ruta, clave)
        t = d.get_toc(simple=True)
        d.close()
        return t
    except Exception:
        return []


def _poner_marcadores(pdf, entradas):
    """entradas: [(nivel, título, índice_de_hoja_nuevo)] en orden. Arma el árbol."""
    import pikepdf
    if not entradas:
        return
    try:
        with pdf.open_outline() as o:
            o.root.clear()
            pila = []  # (nivel, item)
            for nivel, titulo, hoja in entradas:
                item = pikepdf.OutlineItem(str(titulo), int(hoja))
                while pila and pila[-1][0] >= nivel:
                    pila.pop()
                if pila:
                    pila[-1][1].children.append(item)
                else:
                    o.root.append(item)
                pila.append((nivel, item))
    except Exception:
        pass


def _copiar_hojas(destino, origen, indices):
    """Copia hojas de un PDF a otro. Si el PDF tiene formulario (campos para llenar),
    se usa la copia que conserva los campos; si no, la copia rápida."""
    import warnings
    try:
        tiene_form = "/AcroForm" in origen.Root and len(origen.Root.AcroForm.get("/Fields", [])) > 0
    except Exception:
        tiene_form = False
    if tiene_form and hasattr(destino, "add_pages_from"):
        with warnings.catch_warnings():
            warnings.simplefilter("ignore")
            destino.add_pages_from(origen, list(indices))
        return
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        for i in indices:
            destino.pages.append(origen.pages[i])


def construir(items, salida, claves=None, progreso=None, marcadores=True):
    """Arma un PDF nuevo con una lista de hojas.
    Cada item es un dict: {"src": ruta o None (hoja en blanco), "pag": índice,
    "rot": giro extra (0/90/180/270), "ancho"/"alto": tamaño de la hoja en blanco}.
    Sirve para reordenar, quitar, duplicar, insertar, girar y extraer.
    Conserva los marcadores del PDF principal (los de hojas quitadas se borran).
    progreso(hechos, total, texto)."""
    import pikepdf
    claves = claves or {}
    out = pikepdf.new()
    abiertos = {}
    total = len(items)
    try:
        for k, it in enumerate(items):
            src = it.get("src")
            if src is None:
                out.add_blank_page(page_size=(it.get("ancho", 612), it.get("alto", 792)))
            else:
                if src not in abiertos:
                    abiertos[src] = abrir_rapido(src, claves.get(src))
                _copiar_hojas(out, abiertos[src], [it["pag"]])
            if it.get("rot"):
                out.pages[-1].rotate(it["rot"] % 360, relative=True)
            if progreso and k % 25 == 0:
                progreso(k, total * 2, "Copiando hojas…")
        if marcadores:
            principal = next((it["src"] for it in items if it.get("src")), None)
            if principal:
                nuevo_de = {}
                for k, it in enumerate(items):
                    if it.get("src") == principal and it["pag"] not in nuevo_de:
                        nuevo_de[it["pag"]] = k
                entradas = [(n, t, nuevo_de[p - 1]) for n, t, p in _toc(principal, claves.get(principal))
                            if (p - 1) in nuevo_de]
                _poner_marcadores(out, entradas)
        avance = (lambda pct: progreso(total + int(total * pct / 100), total * 2, "Guardando…")) if progreso else None
        return guardar_rapido(out, salida, avance)
    finally:
        for d in abiertos.values():
            try:
                d.close()
            except Exception:
                pass


def unir(rutas, salida, claves=None, marcadores=True, progreso=None):
    """Une varios PDF en uno, sin recomprimir. Si 'marcadores', cada archivo queda como
    un marcador, con sus propios marcadores adentro."""
    import pikepdf
    claves = claves or {}
    out = pikepdf.new()
    abiertos = []
    entradas = []
    try:
        for k, ruta in enumerate(rutas):
            if progreso:
                progreso(k, len(rutas) + 1, os.path.basename(ruta))
            pdf = abrir_rapido(ruta, claves.get(ruta))
            abiertos.append(pdf)
            inicio = len(out.pages)
            _copiar_hojas(out, pdf, range(len(pdf.pages)))
            if marcadores:
                entradas.append((1, nombre_base(ruta), inicio))
                for n, t, p in _toc(ruta, claves.get(ruta)):
                    entradas.append((n + 1, t, inicio + p - 1))
        if marcadores:
            _poner_marcadores(out, entradas)
        avance = (lambda pct: progreso(len(rutas), len(rutas) + 1, f"Guardando… {pct} %")) if progreso else None
        r = guardar_rapido(out, salida, avance)
        if progreso:
            progreso(len(rutas) + 1, len(rutas) + 1, "")
        return r
    finally:
        for d in abiertos:
            try:
                d.close()
            except Exception:
                pass


def girar(ruta, salida, grados, paginas=None, clave=None):
    """Gira hojas (todas si 'paginas' es None). grados: 90, 180, 270 (o -90)."""
    pdf = abrir_rapido(ruta, clave)
    for i in (paginas if paginas is not None else range(len(pdf.pages))):
        if i % 20 == 0:
            _paso(i, len(pdf.pages), f"Hoja {i + 1} de {len(pdf.pages)}")
        pdf.pages[i].rotate(grados % 360, relative=True)
    return guardar_rapido(pdf, salida)


def guardar_paginas(pdf, paginas, salida, progreso=None):
    """Guarda las hojas 'paginas' (índices) de un PDF abierto con abrir_rapido."""
    import pikepdf
    nuevo = pikepdf.new()
    _copiar_hojas(nuevo, pdf, paginas)
    return guardar_rapido(nuevo, salida, progreso, avisar=False)


# ------------------------------------------------------------------ dividir
class Analisis:
    """Lo que pesa cada hoja, sabiendo qué imágenes y letras comparten.
    Así el peso de una parte = lo que usan sus hojas, contado UNA vez."""

    def __init__(self, pdf, objetos, tamanos, temporal=None):
        self.pdf = pdf
        self.temporal = temporal    # copia sin repetidos (si hizo falta), se borra al cerrar
        self.objetos = objetos      # por hoja: conjunto de objetos que usa
        self.tamanos = tamanos      # objeto -> bytes
        self.pesos = [sum(tamanos[o] for o in s) for s in objetos]  # cada hoja sola

    def peso(self, hojas):
        usados = set()
        for i in hojas:
            usados |= self.objetos[i]
        return sum(self.tamanos[o] for o in usados) + 1500

    def cerrar(self):
        try:
            self.pdf.close()
        except Exception:
            pass
        if self.temporal:
            try:
                os.remove(self.temporal)
            except OSError:
                pass


def _tamano_objeto(o):
    import pikepdf
    try:
        if isinstance(o, pikepdf.Stream):
            largo = int(o.stream_dict.get("/Length", 0))
            return largo + len(o.stream_dict.unparse()) + 40
        return len(o.unparse()) + 20
    except Exception:
        return 100


def analizar(ruta, clave=None, progreso=None, cancelar=None):
    """Recorre cada hoja y anota qué objetos usa (contenido, imágenes, letras...).
    Si el PDF trae letras o imágenes repetidas, se usa una sola copia de cada una."""
    import pikepdf
    # progreso(hechos, total): aquí siempre total = 100 (porcentaje de toda la carga)
    pdf = abrir_rapido(ruta, clave, progreso=(lambda p: progreso(int(p * 0.5), 100)) if progreso else None)
    temporal = None
    tamanos = {}
    objetos = []
    total = len(pdf.pages)
    for n, pagina in enumerate(pdf.pages):
        if cancelar is not None and cancelar.is_set():
            break
        propio = pagina.obj.objgen
        usados = set()
        pila = [pagina.obj]
        vistos_directos = 0
        while pila:
            o = pila.pop()
            if isinstance(o, pikepdf.Dictionary) or isinstance(o, pikepdf.Stream):
                d = o.stream_dict if isinstance(o, pikepdf.Stream) else o
                tipo = d.get("/Type")
                if tipo in (pikepdf.Name.Page, pikepdf.Name.Pages) and o.is_indirect and o.objgen != propio:
                    continue  # no meterse en otras hojas
            if o.is_indirect:
                g = o.objgen
                if g in usados:
                    continue
                usados.add(g)
                if g not in tamanos:
                    tamanos[g] = _tamano_objeto(o)
            if isinstance(o, pikepdf.Stream):
                hijos = o.stream_dict.items()
            elif isinstance(o, pikepdf.Dictionary):
                hijos = o.items()
            elif isinstance(o, pikepdf.Array):
                hijos = enumerate(o)
            else:
                continue
            for clave_h, v in hijos:
                if clave_h in ("/Parent", "/P"):
                    continue
                if isinstance(v, (pikepdf.Dictionary, pikepdf.Array, pikepdf.Stream)):
                    pila.append(v)
                    vistos_directos += 1
        objetos.append(usados)
        if progreso and n % 20 == 0:
            progreso(50 + int(n * 50 / max(1, total)), 100)
    return Analisis(pdf, objetos, tamanos, temporal)


def plan_por_tamano(analisis, limite):
    """Partes de hojas seguidas, lo más llenas posible sin pasar 'limite'.
    Una hoja que sola pasa el límite queda sola en su parte."""
    partes, actual, usados, suma = [], [], set(), 1500
    for i, objs in enumerate(analisis.objetos):
        nuevos = objs - usados
        extra = sum(analisis.tamanos[o] for o in nuevos)
        if actual and suma + extra > limite:
            partes.append(actual)
            actual, usados, suma = [], set(), 1500
            nuevos = objs
            extra = sum(analisis.tamanos[o] for o in nuevos)
        actual.append(i)
        usados |= nuevos
        suma += extra
    if actual:
        partes.append(actual)
    return partes


def dividir_por_tamano(ruta, limite, carpeta, base=None, clave=None, plan=None,
                       progreso=None, cancelar=None, analisis=None):
    """Divide por peso máximo, sin comprimir. Al guardar cada parte revisa su peso real;
    si alguna se pasara, mueve hojas a la parte siguiente."""
    base = base or nombre_base(ruta)
    propio = analisis is None
    if analisis is None:
        analisis = analizar(ruta, clave, cancelar=cancelar)
    try:
        if plan is None:
            plan = plan_por_tamano(analisis, limite)
        pendientes = [list(p) for p in plan]
        total = sum(len(p) for p in pendientes)
        salidas, n, hechas = [], 0, 0
        while pendientes:
            if cancelar is not None and cancelar.is_set():
                break
            parte = pendientes.pop(0)
            n += 1
            salida = os.path.join(carpeta, nombre_parte(base, n) + ".pdf")
            if progreso:
                progreso(hechas, total, os.path.basename(salida))
            guardar_paginas(analisis.pdf, parte, salida)
            real = os.path.getsize(salida)
            while len(parte) > 1 and real > limite:
                # se pasó: quitar de un solo las hojas que sobran (proporcional), no de una en una
                quitar = max(1, min(len(parte) - 1, int(len(parte) * (1 - limite / real) * 1.15) + 1))
                sobran, parte = parte[-quitar:], parte[:-quitar]
                if pendientes and pendientes[0] and pendientes[0][0] == sobran[-1] + 1:
                    pendientes[0][:0] = sobran
                else:
                    pendientes.insert(0, sobran)
                guardar_paginas(analisis.pdf, parte, salida)
                real = os.path.getsize(salida)
            hechas += len(parte)
            salidas.append(salida)
        if progreso:
            progreso(total, total, "")
        return salidas
    finally:
        if propio:
            analisis.cerrar()


def pesos_por_hoja(ruta, clave=None, progreso=None, cancelar=None):
    """Lo que pesa cada hoja por separado (sin comprimir nada)."""
    a = analizar(ruta, clave, progreso, cancelar)
    try:
        return a.pesos
    finally:
        a.cerrar()


def dividir_rangos(ruta, texto_rangos, carpeta, base=None, clave=None):
    pdf = abrir_rapido(ruta, clave)
    try:
        grupos = interpretar_rangos(texto_rangos, len(pdf.pages))
        base = base or nombre_base(ruta)
        salidas = []
        for n, g in enumerate(grupos, 1):
            _paso(n - 1, len(grupos), f"Parte {n} de {len(grupos)}")
            salidas.append(guardar_paginas(pdf, g, os.path.join(carpeta, nombre_parte(base, n) + ".pdf")))
        return salidas
    finally:
        pdf.close()


def dividir_cada_hoja(ruta, carpeta, base=None, clave=None, cada=1):
    """Un archivo por cada 'cada' hojas."""
    pdf = abrir_rapido(ruta, clave)
    try:
        base = base or nombre_base(ruta)
        salidas = []
        total = len(pdf.pages)
        partes_total = (total + max(1, cada) - 1) // max(1, cada)
        for n, inicio in enumerate(range(0, total, max(1, cada)), 1):
            if n % 5 == 1:
                _paso(n - 1, partes_total, f"Parte {n} de {partes_total}")
            salida = os.path.join(carpeta, nombre_parte(base, n, "hoja" if cada == 1 else "parte") + ".pdf")
            salidas.append(guardar_paginas(pdf, range(inicio, min(total, inicio + cada)), salida))
        return salidas
    finally:
        pdf.close()


# ------------------------------------------------- vigilar el tamaño
_RX_NOMBRE = re.compile(rb"/([^\s/\[\]()<>{}%]+)")


def _limpiar_recursos(pdf, cancelar=None, progreso=None):
    """Deja en cada hoja solo los recursos (letras, imágenes, estilos) que de verdad usa.
    Hace lo mismo que remove_unreferenced_resources de qpdf, pero hoja por hoja, así la
    pantalla no se congela con PDF de miles de hojas."""
    import pikepdf
    categorias = ("/XObject", "/Font", "/ExtGState", "/Pattern", "/Shading", "/ColorSpace", "/Properties")
    total = len(pdf.pages)
    for n, pagina in enumerate(pdf.pages):
        if cancelar is not None and cancelar.is_set():
            return
        if progreso and n % 10 == 0:
            progreso(n * 100 / max(1, total))
        try:
            res = pagina.obj.get("/Resources")
            if res is None:
                res = pagina.resources  # heredado de /Pages
            if not isinstance(res, pikepdf.Dictionary):
                continue
            # nombres usados en el contenido de la hoja (/F1, /Im3...): una búsqueda rápida
            # en el texto del contenido, sin desarmarlo todo
            contenido = pagina.obj.get("/Contents")
            partes = contenido if isinstance(contenido, pikepdf.Array) else [contenido]
            usados = set()
            for c in partes:
                if isinstance(c, pikepdf.Stream):
                    usados.update("/" + n.decode("latin-1") for n in _RX_NOMBRE.findall(c.read_bytes()))
            nuevo = pikepdf.Dictionary()
            cambio = False
            for k, v in res.items():
                if k in categorias and isinstance(v, pikepdf.Dictionary):
                    sub = pikepdf.Dictionary({n: o for n, o in v.items() if n in usados})
                    if len(sub) != len(v):
                        cambio = True
                    nuevo[k] = sub
                else:
                    nuevo[k] = v
            if cambio:
                pagina.obj.Resources = nuevo
        except Exception:
            continue


_SALTAR_CLAVES = {"/Parent", "/P", "/StructParents", "/StructParent", "/B", "/Dest", "/A", "/PZ"}


def _streams_de_hojas(pdf):
    """Los streams (contenido, letras, imágenes...) que usan las hojas, recorriendo
    desde cada hoja. Se hace paso a paso en vez de pedir TODOS los objetos del archivo
    de una vez: así la pantalla no se congela con PDF enormes."""
    import pikepdf
    vistos, streams = set(), []
    pila = [pg.obj for pg in pdf.pages]
    for pg in pila:
        vistos.add(pg.objgen)
    while pila:
        c = pila.pop()
        if isinstance(c, pikepdf.Stream):
            streams.append(c)
            c = c.stream_dict
        if isinstance(c, pikepdf.Dictionary):
            hijos = [v for k, v in c.items() if k not in _SALTAR_CLAVES]
        elif isinstance(c, pikepdf.Array):
            hijos = list(c)
        else:
            continue
        for v in hijos:
            if isinstance(v, (pikepdf.Stream, pikepdf.Dictionary, pikepdf.Array)):
                if v.is_indirect:
                    if v.objgen in vistos:
                        continue
                    vistos.add(v.objgen)
                    if isinstance(v, pikepdf.Dictionary) and v.get("/Type") in ("/Page", "/Pages"):
                        continue
                pila.append(v)
    return streams


def _unificar_repetidos(pdf, progreso=None):
    """Hace que todas las hojas usen UNA sola copia de cada letra o imagen repetida
    (mismo contenido byte a byte). Las copias sobrantes se descartan al guardar.
    Devuelve los bytes que se ahorran."""
    import hashlib
    import pikepdf
    canonico, reemplazo, ahorro = {}, {}, 0
    streams = _streams_de_hojas(pdf)
    if progreso:
        progreso(30)
    for k, o in enumerate(streams):
        if progreso and k % 50 == 0:
            progreso(30 + k * 50 / max(1, len(streams)))
        if isinstance(o, pikepdf.Stream):
            try:
                datos = o.read_raw_bytes()
            except Exception:
                continue
            if len(datos) < 256:
                continue
            clave = hashlib.md5(datos + o.stream_dict.unparse()).digest()
            if clave in canonico:
                reemplazo[o.objgen] = canonico[clave]
                ahorro += len(datos)
            else:
                canonico[clave] = o
    if not reemplazo:
        return 0

    # Se recorren solo los objetos que usan las hojas (recursos, letras, imágenes,
    # anotaciones), no todo el archivo: en PDF con cientos de miles de objetos
    # (estructura de accesibilidad, etc.) esto es mucho más rápido.
    saltar = _SALTAR_CLAVES
    vistos = set()
    pila = []
    for pagina in pdf.pages:
        pila.append(pagina.obj)
    while pila:
        c = pila.pop()
        if isinstance(c, pikepdf.Stream):
            c = c.stream_dict
        if isinstance(c, pikepdf.Dictionary):
            pares = [(k, v) for k, v in c.items() if k not in saltar]
        elif isinstance(c, pikepdf.Array):
            pares = list(enumerate(c))
        else:
            continue
        for k, v in pares:
            if isinstance(v, (pikepdf.Stream, pikepdf.Dictionary, pikepdf.Array)):
                if v.is_indirect:
                    if v.objgen in reemplazo:
                        c[k] = reemplazo[v.objgen]
                        v = reemplazo[v.objgen]
                    if v.objgen in vistos:
                        continue
                    vistos.add(v.objgen)
                    if isinstance(v, pikepdf.Dictionary) and v.get("/Type") == "/Page":
                        continue
                pila.append(v)
    return ahorro


def optimizar_sin_perdida(ruta, salida=None, progreso=None, clave=None):
    """Quita lo repetido (letras e imágenes idénticas guardadas varias veces) y lo que
    no se usa. No toca la calidad de nada; las imágenes quedan byte a byte iguales.
    Devuelve (antes, después)."""
    salida = salida or ruta
    antes = os.path.getsize(ruta)
    pdf = abrir_rapido(ruta, clave)
    tmp = salida + ".opt_motorpdf"
    guardar_rapido(pdf, tmp, progreso)
    despues = os.path.getsize(tmp)
    if despues < antes:
        os.replace(tmp, salida)
    else:
        os.remove(tmp)
        if os.path.abspath(salida) != os.path.abspath(ruta):
            shutil.copyfile(ruta, salida)
        despues = antes
    return antes, despues


def vigilar_tamano(salida, peso_original, limite=1.2):
    """Si el resultado pesa más del 20 % que el original, lo optimiza sin perder calidad.
    Devuelve {"antes", "despues", "optimizado", "sigue_grande"}."""
    actual = os.path.getsize(salida)
    r = {"antes": actual, "despues": actual, "optimizado": False, "sigue_grande": False}
    if not peso_original or actual <= peso_original * limite:
        return r
    try:
        _, despues = optimizar_sin_perdida(salida)
        r.update(despues=despues, optimizado=despues < actual)
    except Exception:
        pass
    r["sigue_grande"] = r["despues"] > peso_original * limite
    return r


# ---------------------------------------------------------------- comprimir
NIVELES_COMPRESION = {
    # nivel: (dpi a partir del cual se reduce, dpi final, calidad JPG)
    "baja": (200, 150, 85),
    "media": (150, 120, 70),
    "alta": (110, 90, 50),
}


def comprimir(ruta, salida, nivel="media", clave=None, progreso=None, cancelar=None):
    """Baja el peso del PDF:
    1) quita las letras e imágenes repetidas (sin perder calidad),
    2) achica y recomprime cada imagen UNA sola vez (aunque se use en cientos de hojas),
    3) guarda sin volver a procesar todo el archivo (rápido aunque tenga miles de hojas).
    Si el resultado pesa más que el original, deja una copia del original.
    progreso(hechos, total, texto); cancelar = threading.Event."""
    import pikepdf
    from PIL import Image
    umbral, objetivo, calidad = NIVELES_COMPRESION.get(nivel, NIVELES_COMPRESION["media"])
    # tamaño máximo (lado largo) pensando en una hoja carta/oficio completa
    lado_umbral, lado_objetivo = int(umbral * 11), int(objetivo * 11)
    _avisar(progreso, 0, 0, "Preparando el PDF…")
    pdf = abrir_rapido(ruta, clave)
    try:
        mascaras = set()
        imagenes = []
        for o in _streams_de_hojas(pdf):
            if o.get("/Subtype") == "/Image":
                imagenes.append(o)
                for k in ("/SMask", "/Mask"):
                    m = o.get(k)
                    if isinstance(m, pikepdf.Stream):
                        mascaras.add(m.objgen)
        total = len(imagenes)
        for n, o in enumerate(imagenes):
            _revisar_cancelar(cancelar)
            if n % 3 == 0:
                _avisar(progreso, n, total, f"Comprimiendo imagen {n + 1} de {total}")
            try:
                _comprimir_imagen(o, mascaras, lado_umbral, lado_objetivo, calidad, Image, pikepdf)
            except Exception:
                continue  # si una imagen no se puede leer, se deja como estaba
        _revisar_cancelar(cancelar)
        _avisar(progreso, total, total, "Guardando…")
        tmp = salida + ".tmpc_motorpdf"
        guardar_rapido(pdf, tmp)
    except Exception:
        try:
            pdf.close()
        except Exception:
            pass
        raise
    if os.path.getsize(tmp) >= os.path.getsize(ruta) and os.path.abspath(ruta) != os.path.abspath(salida):
        shutil.copyfile(ruta, tmp)
    os.replace(tmp, salida)
    return salida


def _comprimir_imagen(o, mascaras, lado_umbral, lado_objetivo, calidad, Image, pikepdf):
    """Achica y pasa a JPG una imagen del PDF si así pesa menos."""
    if o.objgen in mascaras or o.get("/ImageMask", False) or int(o.get("/BitsPerComponent", 8)) < 8:
        return False
    original = len(o.read_raw_bytes())
    if original < 20000:
        return False  # imágenes chiquitas: no vale la pena
    smask = o.get("/SMask")
    if isinstance(smask, pikepdf.Stream) and "/Matte" in smask:
        return False  # transparencia especial: se deja tal cual para no cambiar los bordes
    import warnings
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        img = pikepdf.PdfImage(o).as_pil_image()
    if img.mode in ("1", "P", "LA", "PA", "RGBA", "I", "I;16", "F", "CMYK", "LAB", "YCbCr"):
        img = img.convert("L" if img.mode in ("1", "LA", "I", "I;16", "F") else "RGB")
    if img.mode not in ("RGB", "L"):
        img = img.convert("RGB")
    w, h = img.size
    largo = max(w, h)
    if largo > lado_umbral:
        escala = lado_objetivo / largo
        img = img.resize((max(1, int(w * escala)), max(1, int(h * escala))), Image.LANCZOS)
    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=calidad, optimize=True)
    datos = buf.getvalue()
    if len(datos) >= original * 0.9:
        return False  # no gana nada: se deja como estaba
    o.write(datos, filter=pikepdf.Name.DCTDecode)
    o.Width, o.Height = img.size
    o.ColorSpace = pikepdf.Name.DeviceGray if img.mode == "L" else pikepdf.Name.DeviceRGB
    o.BitsPerComponent = 8
    for k in ("/DecodeParms", "/Decode", "/Intent"):
        if k in o:
            del o[k]
    return True


# ---------------------------------------------------------------- seguridad
def proteger(ruta, salida, clave_abrir="", clave_duenio="", imprimir=True, copiar=True,
             modificar=False, clave=None):
    """Pone contraseña. 'clave_abrir' vacía = se abre sin clave pero con restricciones."""
    doc = abrir(ruta, clave)
    permisos = pymupdf.PDF_PERM_ACCESSIBILITY
    if imprimir:
        permisos |= pymupdf.PDF_PERM_PRINT | pymupdf.PDF_PERM_PRINT_HQ
    if copiar:
        permisos |= pymupdf.PDF_PERM_COPY
    if modificar:
        permisos |= pymupdf.PDF_PERM_MODIFY | pymupdf.PDF_PERM_ANNOTATE | pymupdf.PDF_PERM_FORM | pymupdf.PDF_PERM_ASSEMBLE
    duenio = clave_duenio or clave_abrir or os.urandom(12).hex()
    tmp = salida + ".tmp_motorpdf"
    os.makedirs(os.path.dirname(os.path.abspath(salida)), exist_ok=True)
    doc.save(tmp, garbage=3, deflate=True, encryption=pymupdf.PDF_ENCRYPT_AES_256,
             user_pw=clave_abrir or "", owner_pw=duenio, permissions=permisos)
    doc.close()
    os.replace(tmp, salida)
    return salida


def desproteger(ruta, salida, clave=None):
    """Quita la contraseña y las restricciones (imprimir, copiar...).
    Si pide clave para abrirse, hay que darla."""
    import pikepdf
    try:
        pdf = pikepdf.open(ruta, password=clave or "")
    except pikepdf.PasswordError:
        raise ErrorProtegido("El PDF tiene contraseña para abrirse.")
    except Exception as e:
        raise ErrorDanado(str(e))
    tmp = salida + ".tmp_motorpdf"
    os.makedirs(os.path.dirname(os.path.abspath(salida)), exist_ok=True)
    pdf.save(tmp, progress=lambda pct: _paso(pct, 100, "Guardando…"))
    pdf.close()
    os.replace(tmp, salida)
    return salida


def reparar(ruta, salida, clave=None):
    """Intenta rescatar un PDF dañado. Primero con un método, si falla con otro."""
    errores = []
    try:
        doc = pymupdf.open(ruta)
        if doc.needs_pass and not (clave and doc.authenticate(clave)):
            raise ErrorProtegido("El PDF tiene contraseña para abrirse.")
        if doc.page_count > 0:
            tmp = salida + ".tmp_motorpdf"
            os.makedirs(os.path.dirname(os.path.abspath(salida)), exist_ok=True)
            doc.save(tmp, garbage=4, deflate=True, clean=True)
            doc.close()
            os.replace(tmp, salida)
            return salida
        doc.close()
    except ErrorProtegido:
        raise
    except Exception as e:
        errores.append(str(e))
    try:
        import pikepdf
        pdf = pikepdf.open(ruta, password=clave or "", attempt_recovery=True)
        tmp = salida + ".tmp_motorpdf"
        pdf.save(tmp)
        pdf.close()
        os.replace(tmp, salida)
        return salida
    except Exception as e:
        errores.append(str(e))
    raise ErrorDanado("No se pudo rescatar el PDF. " + " | ".join(errores)[:300])


# ------------------------------------------------------------ quitar links
def listar_links(ruta, clave=None):
    """Lista de links por hoja: [(hoja, tipo, destino)]. tipo: 'web', 'interno', 'archivo'."""
    doc = abrir(ruta, clave)
    salida = []
    for p in doc:
        for l in p.get_links():
            salida.append((p.number + 1, _tipo_link(l), l.get("uri") or l.get("file") or
                           (f"Hoja {l.get('page', 0) + 1}" if l.get("kind") == pymupdf.LINK_GOTO else "")))
    doc.close()
    return salida


def _tipo_link(l):
    k = l.get("kind")
    if k == pymupdf.LINK_URI:
        uri = (l.get("uri") or "").lower()
        return "web" if not uri.startswith("file:") else "archivo"
    if k in (pymupdf.LINK_GOTO, pymupdf.LINK_NAMED):
        return "interno"
    if k in (pymupdf.LINK_LAUNCH, pymupdf.LINK_GOTOR):
        return "archivo"
    return "otro"


def quitar_links(ruta, salida, tipos=("web",), clave=None):
    """Quita los links de las hojas. Por defecto solo los que abren páginas web.
    Devuelve (salida, cantidad_quitada)."""
    doc = abrir(ruta, clave)
    quitados = 0
    for n, p in enumerate(doc):
        if n % 10 == 0:
            _paso(n, doc.page_count, f"Hoja {n + 1} de {doc.page_count}")
        for l in p.get_links():
            if _tipo_link(l) in tipos:
                p.delete_link(l)
                quitados += 1
    guardar(doc, salida)
    return salida, quitados


# ------------------------------------------------------------------- foliar
POSICIONES = ["sup_der", "sup_izq", "sup_centro", "inf_der", "inf_izq", "inf_centro"]
FUENTES = {"Helvetica": "helv", "Times": "tiro", "Courier": "cour"}
FUENTES_NEGRITA = {"helv": "hebo", "tiro": "tibo", "cour": "cobo"}

# Tamaños de hoja conocidos (en puntos, vertical): para mostrar "Carta · vertical"
TAMANOS_CONOCIDOS = {"Carta": (612, 792), "Oficio": (612, 1008), "A4": (595, 842), "Legal": (612, 1008),
                     "A3": (842, 1191), "Media carta": (396, 612)}


def describir_hoja(ancho, alto):
    """(nombre del tamaño, 'vertical'/'horizontal') de una hoja como se ve."""
    orientacion = "horizontal" if ancho > alto else "vertical"
    a, b = sorted((ancho, alto))
    for nombre, (w, h) in TAMANOS_CONOCIDOS.items():
        if abs(a - w) < 6 and abs(b - h) < 6:
            return nombre, orientacion
    return f"{ancho / 72 * 2.54:.1f} × {alto / 72 * 2.54:.1f} cm", orientacion


def _rect_visible(pagina, posicion, ancho_txt, alto_txt, margen):
    """Rectángulo en la hoja tal como se VE (respetando el giro y el tamaño de CADA hoja).
    posicion: una de POSICIONES, o ("libre", fx, fy) = centro del folio en fracciones
    del ancho y alto de la hoja (0..1)."""
    r = pagina.rect  # ya está girado como se ve
    if isinstance(posicion, (tuple, list)):
        _, fx, fy = posicion
        x0 = r.x0 + fx * r.width - ancho_txt / 2
        y0 = r.y0 + fy * r.height - alto_txt / 2
        x0 = min(max(r.x0, x0), r.x1 - ancho_txt)
        y0 = min(max(r.y0, y0), r.y1 - alto_txt)
        return pymupdf.Rect(x0, y0, x0 + ancho_txt, y0 + alto_txt)
    if posicion.endswith("der"):
        x0 = r.x1 - margen - ancho_txt
    elif posicion.endswith("izq"):
        x0 = r.x0 + margen
    else:
        x0 = (r.x0 + r.x1 - ancho_txt) / 2
    y0 = r.y0 + margen if posicion.startswith("sup") else r.y1 - margen - alto_txt
    return pymupdf.Rect(x0, y0, x0 + ancho_txt, y0 + alto_txt)


def texto_folio(numero, prefijo="Folio ", digitos=3, sufijo="", total=None, con_total=False, palabra_de="de"):
    t = f"{prefijo}{str(numero).zfill(digitos)}"
    if con_total and total:
        t += f" {palabra_de} {str(total).zfill(digitos)}"
    return t + sufijo


_UNIDADES = ["CERO", "UNO", "DOS", "TRES", "CUATRO", "CINCO", "SEIS", "SIETE", "OCHO", "NUEVE", "DIEZ", "ONCE",
             "DOCE", "TRECE", "CATORCE", "QUINCE", "DIECISÉIS", "DIECISIETE", "DIECIOCHO", "DIECINUEVE", "VEINTE",
             "VEINTIUNO", "VEINTIDÓS", "VEINTITRÉS", "VEINTICUATRO", "VEINTICINCO", "VEINTISÉIS", "VEINTISIETE",
             "VEINTIOCHO", "VEINTINUEVE"]
_DECENAS = {3: "TREINTA", 4: "CUARENTA", 5: "CINCUENTA", 6: "SESENTA", 7: "SETENTA", 8: "OCHENTA", 9: "NOVENTA"}
_CENTENAS = {1: "CIENTO", 2: "DOSCIENTOS", 3: "TRESCIENTOS", 4: "CUATROCIENTOS", 5: "QUINIENTOS",
             6: "SEISCIENTOS", 7: "SETECIENTOS", 8: "OCHOCIENTOS", 9: "NOVECIENTOS"}


def _hasta_999(n):
    if n < 30:
        return _UNIDADES[n]
    if n < 100:
        d, u = divmod(n, 10)
        return _DECENAS[d] + (f" Y {_UNIDADES[u]}" if u else "")
    if n == 100:
        return "CIEN"
    c, resto = divmod(n, 100)
    return _CENTENAS[c] + (" " + _hasta_999(resto) if resto else "")


def _apocope(texto):
    """'UNO' -> 'UN' delante de MIL / MILLONES (VEINTIÚN MIL, TREINTA Y UN MIL)."""
    if texto.endswith("VEINTIUNO"):
        return texto[:-9] + "VEINTIÚN"
    if texto.endswith("UNO"):
        return texto[:-3] + "UN"
    return texto


def numero_a_letras(n):
    """3 -> 'TRES', 123 -> 'CIENTO VEINTITRÉS', 2021 -> 'DOS MIL VEINTIUNO' (español, mayúsculas)."""
    n = int(n)
    if n < 0:
        return "MENOS " + numero_a_letras(-n)
    if n < 1000:
        return _hasta_999(n)
    if n < 1000000:
        miles, resto = divmod(n, 1000)
        texto = "MIL" if miles == 1 else _apocope(_hasta_999(miles)) + " MIL"
        return texto + (" " + _hasta_999(resto) if resto else "")
    millones, resto = divmod(n, 1000000)
    texto = "UN MILLÓN" if millones == 1 else _apocope(numero_a_letras(millones)) + " MILLONES"
    return texto + (" " + numero_a_letras(resto) if resto else "")


_RE_CORCHETE = re.compile(r"\[([^\[\]]*)]")
_RE_NUMERO = re.compile(r"\d+")
_RE_TOTAL = re.compile(r"^(\s*\S+\s+)\d+(.*)$", re.DOTALL)


def analizar_ejemplo(ejemplo):
    """Mejora 5 (plantillador): el usuario escribe un EJEMPLO de folio (ej. 'FOLIO 1 DE 50 [UNO DE
    CINCUENTA]') y esto lo separa en las piezas que ya entiende Foliar: prefijo, sufijo, cuántos
    dígitos (ceros a la izquierda), si lleva el total y con qué palabra, y si además lleva el
    número en letras. El número de inicio NUNCA sale de aquí, siempre de "Empieza en".
    Devuelve dict con con_numero/en_letras en False cuando no se detectó esa parte: esos casos no
    deben tocar las opciones que ya tenía el usuario."""
    if not ejemplo:
        return {"con_numero": False, "prefijo": "", "sufijo": "", "digitos": 0, "con_total": False,
                "palabra_de": "de", "en_letras": False, "texto_letras": None}
    texto = ejemplo
    en_letras = False
    m = _RE_CORCHETE.search(texto)
    if m:
        en_letras = True
        # lo de dentro del corchete no se usa (el texto en letras lo arma esta misma función
        # pegando el prefijo con el número real en letras); el corchete solo marca "aquí también".
        texto = (texto[:m.start()] + " " + texto[m.end():]).strip()
    mn = _RE_NUMERO.search(texto)
    if not mn:
        # no hay ningún número suelto: todo es texto fijo, no se toca lo demás
        return {"con_numero": False, "prefijo": texto, "sufijo": "", "digitos": 0, "con_total": False,
                "palabra_de": "de", "en_letras": en_letras, "texto_letras": texto}
    prefijo = texto[:mn.start()]
    digitos = len(mn.group())
    resto = texto[mn.end():]
    con_total, palabra_de, sufijo = False, "de", resto
    mt = _RE_TOTAL.match(resto)
    if mt:
        con_total = True
        palabra_de = mt.group(1).strip()
        sufijo = mt.group(2)
    # el texto en letras usa el mismo prefijo que el número (sin el número ni el total)
    return {"con_numero": True, "prefijo": prefijo, "sufijo": sufijo, "digitos": digitos,
            "con_total": con_total, "palabra_de": palabra_de, "en_letras": en_letras, "texto_letras": prefijo}


def previsualizar_ejemplo(ejemplo, numero_de_ejemplo, total_de_ejemplo=None):
    """Cómo quedaría el ejemplo con un número (y total) de muestra. El número real de verdad
    siempre sale de 'Empieza en'; esto es solo para que el usuario vea el resultado."""
    r = analizar_ejemplo(ejemplo)
    prefijo = r["prefijo"] if r["con_numero"] else "Folio "
    sufijo = r["sufijo"] if r["con_numero"] else ""
    digitos = r["digitos"] if r["con_numero"] else 3
    con_total = r["con_total"] if r["con_numero"] else False
    palabra_de = r["palabra_de"] if r["con_numero"] else "de"
    principal = texto_folio(numero_de_ejemplo, prefijo, digitos, sufijo=sufijo, total=total_de_ejemplo,
                             con_total=con_total, palabra_de=palabra_de)
    if r["en_letras"]:
        letras = f"{r['texto_letras'] or ''}{numero_a_letras(numero_de_ejemplo)}".strip()
        return f"{principal}   [{letras}]"
    return principal


def color_de_hex(texto):
    """'#c00000' -> (0.75, 0, 0)"""
    texto = texto.lstrip("#")
    return tuple(int(texto[i:i + 2], 16) / 255 for i in (0, 2, 4))


def _hojas_foliadas(total_hojas, saltar, paginas):
    return [i for i in (paginas if paginas is not None else range(total_hojas)) if i >= saltar]


def foliar(ruta, salida, prefijo="Folio ", inicio=1, digitos=3, posicion="sup_der",
           tamano=11, fuente="Helvetica", negrita=True, color=(0.75, 0.0, 0.0),
           margen=24, saltar=0, recuadro=False, con_total=False, paginas=None, clave=None, palabra_de="de",
           sufijo="", en_letras=False, texto_letras="FOLIO ", con_numeros=True, por_hoja=None):
    """Pone folio a cada hoja. 'saltar' = cuántas hojas del inicio no llevan folio.
    'paginas' = lista de índices a foliar (None = todas).
    fuente: 'Helvetica', 'Times', 'Courier' o la ruta de una letra instalada (.ttf/.otf).
    color: (r, g, b) de 0 a 1, o '#rrggbb'."""
    doc = abrir(ruta, clave)
    _foliar_doc(doc, prefijo, inicio, digitos, posicion, tamano, fuente, negrita, color,
                margen, saltar, recuadro, con_total, paginas, palabra_de=palabra_de, sufijo=sufijo,
                en_letras=en_letras, texto_letras=texto_letras, con_numeros=con_numeros, por_hoja=por_hoja)
    try:
        doc.subset_fonts()  # la letra incluida solo lleva los caracteres usados (pesa poco)
    except Exception:
        pass
    return guardar(doc, salida)


def _preparar_fuente(doc, fuente, negrita):
    """Devuelve (nombre para insertar, objeto Font para medir)."""
    if fuente and os.path.isfile(str(fuente)):
        return "FolioLetra", pymupdf.Font(fontfile=fuente)
    nombre = FUENTES.get(fuente, "helv")
    if negrita:
        nombre = FUENTES_NEGRITA.get(nombre, nombre)
    return nombre, pymupdf.Font(nombre)


def _foliar_doc(doc, prefijo, inicio, digitos, posicion, tamano, fuente, negrita, color,
                margen, saltar, recuadro, con_total, paginas, numero_de=None, palabra_de="de", sufijo="",
                en_letras=False, texto_letras="FOLIO ", con_numeros=True, por_hoja=None):
    """por_hoja: {índice: cambios solo para esa hoja}: omitir, dx, dy (mover en puntos),
    color, tamano, fuente, negrita, recuadro. Lo que no se cambia usa lo general."""
    if isinstance(color, str):
        color = color_de_hex(color)
    nombre_fuente, letra = _preparar_fuente(doc, fuente, negrita)
    archivo_letra = fuente if os.path.isfile(str(fuente)) else None
    por_hoja = por_hoja or {}
    base = (color, tamano, nombre_fuente, letra, archivo_letra, recuadro)
    elegidas = [i for i in _hojas_foliadas(doc.page_count, saltar, paginas)
                if not por_hoja.get(i, {}).get("omitir")]  # las omitidas no llevan folio ni cuentan
    total = inicio + len(elegidas) - 1 if numero_de is None else numero_de[1]
    for n, i in enumerate(elegidas):
        if numero_de is None and n % 5 == 0:
            _paso(n, len(elegidas), f"Hoja {n + 1} de {len(elegidas)}")
        p = doc[i]
        color, tamano, nombre_fuente, letra, archivo_letra, recuadro = base
        cambios = por_hoja.get(i) or {}
        dx, dy = float(cambios.get("dx", 0) or 0), float(cambios.get("dy", 0) or 0)
        if cambios:
            color = color_de_hex(cambios["color"]) if isinstance(cambios.get("color"), str) else (cambios.get("color") or color)
            tamano = cambios.get("tamano") or tamano
            recuadro = cambios.get("recuadro", recuadro)
            if cambios.get("fuente") or "negrita" in cambios:
                f_i = cambios.get("fuente") or fuente
                nombre_fuente, letra = _preparar_fuente(doc, f_i, cambios.get("negrita", negrita))
                archivo_letra = f_i if os.path.isfile(str(f_i)) else None
        numero = inicio + n if numero_de is None else numero_de[0]
        texto = texto_folio(numero, prefijo, digitos, sufijo=sufijo or "", total=total, con_total=con_total,
                            palabra_de=palabra_de)
        ancho = letra.text_length(texto, fontsize=tamano) + 10
        alto = tamano * 1.9
        if en_letras and not con_numeros:
            # solo en letras: un renglón 'FOLIO UNO' en el lugar del folio
            texto = f"{texto_letras or ''}{numero_a_letras(numero)}".strip()
            ancho = letra.text_length(texto, fontsize=tamano) + 10
        elif en_letras:
            # dos renglones: el folio en números y, justo debajo, en letras (FOLIO UNO)
            _folio_con_letras(p, texto, f"{texto_letras or ''}{numero_a_letras(numero)}".strip(), posicion,
                              tamano, margen, recuadro, color, letra, nombre_fuente, archivo_letra, dx, dy)
            continue
        visible = _rect_visible(p, posicion, ancho, alto, margen) + (dx, dy, dx, dy)
        real = visible * p.derotation_matrix
        real.normalize()
        if recuadro:
            p.draw_rect(real, color=color, width=0.8)
        # renglón centrado en el recuadro, en la hoja tal como se ve (también si está girada)
        base_y = visible.y0 + (alto + tamano * (letra.ascender + letra.descender)) / 2
        punto = pymupdf.Point(visible.x0 + 5, base_y) * p.derotation_matrix
        p.insert_text(punto, texto, fontname=nombre_fuente, fontfile=archivo_letra, fontsize=tamano,
                      color=color, rotate=p.rotation)
    return doc


def _folio_con_letras(p, texto, texto2, posicion, tamano, margen, recuadro, color, letra, nombre_fuente,
                      archivo_letra, dx=0, dy=0):
    w1 = letra.text_length(texto, fontsize=tamano)
    w2 = letra.text_length(texto2, fontsize=tamano)
    ancho = max(w1, w2) + 10
    alto = tamano * 1.9 + tamano * 1.25
    visible = _rect_visible(p, posicion, ancho, alto, margen) + (dx, dy, dx, dy)
    if recuadro:
        real = visible * p.derotation_matrix
        real.normalize()
        p.draw_rect(real, color=color, width=0.8)
    lado = posicion if isinstance(posicion, str) else "centro"
    base1 = visible.y0 + (tamano * 1.9 + tamano * (letra.ascender + letra.descender)) / 2
    for k, (txt, w) in enumerate(((texto, w1), (texto2, w2))):
        if lado.endswith("der"):
            x = visible.x1 - 5 - w
        elif lado.endswith("izq"):
            x = visible.x0 + 5
        else:
            x = visible.x0 + (ancho - w) / 2
        punto = pymupdf.Point(x, base1 + k * tamano * 1.25) * p.derotation_matrix
        p.insert_text(punto, txt, fontname=nombre_fuente, fontfile=archivo_letra, fontsize=tamano,
                      color=color, rotate=p.rotation)


def vista_previa_folio(ruta, indice, ancho_px=420, clave=None, paginas=None, por_hoja=None, **opciones):
    """Imagen PNG (bytes) de una hoja con el folio aplicado, sin guardar nada.
    Usa EXACTAMENTE la misma función que al guardar, así lo que se ve es lo que queda."""
    doc = abrir(ruta, clave)
    total_hojas = doc.page_count
    temp = pymupdf.open()
    temp.insert_pdf(doc, from_page=indice, to_page=indice)
    doc.close()
    op = dict(opciones)
    saltar = op.get("saltar", 0)
    por_hoja = por_hoja or {}
    elegidas = [i for i in _hojas_foliadas(total_hojas, saltar, paginas) if not por_hoja.get(i, {}).get("omitir")]
    if indice in elegidas:
        numero = op.get("inicio", 1) + elegidas.index(indice)
        total = op.get("inicio", 1) + len(elegidas) - 1
        _foliar_doc(temp, op.get("prefijo", "Folio "), op.get("inicio", 1), op.get("digitos", 3),
                    op.get("posicion", "sup_der"), op.get("tamano", 11), op.get("fuente", "Helvetica"),
                    op.get("negrita", True), op.get("color", (0.75, 0, 0)), op.get("margen", 24), 0,
                    op.get("recuadro", False), op.get("con_total", False), [0], numero_de=(numero, total),
                    palabra_de=op.get("palabra_de", "de"), sufijo=op.get("sufijo", ""),
                    en_letras=op.get("en_letras", False), texto_letras=op.get("texto_letras", "FOLIO "),
                    con_numeros=op.get("con_numeros", True),
                    por_hoja={0: por_hoja[indice]} if indice in por_hoja else None)
    png = renderizar(temp, 0, ancho_px)
    temp.close()
    return png


def letras_instaladas():
    """{"Arial": ruta, "Arial Negrita": ruta, ...} de las letras de la computadora."""
    import glob
    carpetas = []
    if os.name == "nt":
        carpetas.append(os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts"))
        if os.environ.get("LOCALAPPDATA"):
            carpetas.append(os.path.join(os.environ["LOCALAPPDATA"], "Microsoft", "Windows", "Fonts"))
    else:
        carpetas += ["/usr/share/fonts", os.path.expanduser("~/.fonts"), "/Library/Fonts"]
    estilos = {"Regular": "", "Normal": "", "Bold": " Negrita", "Italic": " Cursiva", "Bold Italic": " Negrita Cursiva",
               "Oblique": " Cursiva", "Bold Oblique": " Negrita Cursiva"}
    resultado = {}
    from PIL import ImageFont
    for c in carpetas:
        for ruta in glob.glob(os.path.join(c, "**", "*.*"), recursive=True):
            if not ruta.lower().endswith((".ttf", ".otf")):
                continue
            try:
                familia, estilo = ImageFont.truetype(ruta, 10).getname()
            except Exception:
                continue
            nombre = f"{familia}{estilos.get(estilo, ' ' + estilo if estilo else '')}".strip()
            resultado.setdefault(nombre, ruta)
    return dict(sorted(resultado.items(), key=lambda kv: kv[0].lower()))


# ------------------------------------------------------------------ indexar
# Basado en el "Indexador de PDFs" (v3.0.0): leyendas en cada hoja, en las mismas
# posiciones (1,8 cm de los lados y 0,8 cm de arriba y de abajo).
CM = 28.35
INDEXAR_DEFECTO = {
    "izq_on": True, "izq_texto": "DPOT",
    "abajo_izq_on": False, "abajo_izq_texto": "",
    "der_on": True, "der_modo": "delimitador", "delimitador": " ", "bloque": 0, "der_texto": "",
    "extra_on": False, "extra_pos": "bottom_right", "extra_formato": "{pagina}/{total}",
    "tamano": 20, "color": (1.0, 0.0, 0.0), "fuente": "Helvetica", "negrita": False,
    "letras_on": False, "letras_texto": "FOLIO ", "der_numeros": True,
    # Mejora 6: tramos por leyenda. {clave: [{"desde", "hasta", "texto", "empezar_en"}, ...]}.
    # Mientras la lista de una leyenda esté vacía, esa leyenda sigue como siempre.
    "tramos": {"izq": [], "abajo_izq": [], "der": [], "letras": [], "extra": []},
}
LEYENDAS_INDEXAR = ("izq", "abajo_izq", "der", "letras", "extra")
NOMBRES_LEYENDAS = {"izq": "Arriba a la izquierda", "abajo_izq": "Abajo a la izquierda",
                    "der": "Arriba a la derecha", "letras": "Número en letras", "extra": "Numeración de abajo"}


def buscar_tramo(tramos, numero_global):
    """Mejora 6: el tramo (de una leyenda) que cubre esta hoja (numero_global = posición de la
    hoja entre las que se indexan, 1 = la primera). None si ninguno la cubre (esa leyenda se
    queda sin nada en esa hoja). Devuelve {'texto', 'numero', 'total'} con la numeración propia
    del tramo (empezar_en + posición dentro del tramo)."""
    for tr in tramos:
        desde, hasta = int(tr.get("desde", 1)), int(tr.get("hasta", 1))
        if desde <= numero_global <= hasta:
            empezar_en = int(tr.get("empezar_en", 1))
            numero = empezar_en + (numero_global - desde)
            total = empezar_en + (hasta - desde)
            return {"texto": tr.get("texto", ""), "numero": numero, "total": total}
    return None


def texto_derecho_indexar(nombre_sin_ext, o):
    """Texto de la leyenda superior derecha SIN la numeración."""
    if o.get("der_modo") == "libre":
        return (o.get("der_texto") or "").strip()
    delim = o.get("delimitador") or " "
    if delim in nombre_sin_ext:
        bloques = nombre_sin_ext.split(delim)
        k = int(o.get("bloque", 0) or 0)
        return (bloques[k] if 0 <= k < len(bloques) else bloques[0]).strip()
    return nombre_sin_ext


def formato_numeracion(plantilla, pagina, total):
    """'Página {pagina} de {total}' -> 'Página 3 de 10'. Si la plantilla está mal escrita,
    usa '3/10' en vez de detener todo."""
    try:
        return (plantilla or "{pagina}/{total}").format(pagina=pagina, total=total)
    except (KeyError, IndexError, ValueError):
        return f"{pagina}/{total}"


def _indexar_pagina(p, numero, total, nombre_sin_ext, o, cambios=None):
    """cambios: solo para esta hoja (omitir, dx, dy, color, tamano, fuente, negrita)."""
    if cambios:
        if cambios.get("omitir"):
            return
        o = dict(o)
        o.update({k: v for k, v in cambios.items() if k in ("color", "tamano", "fuente", "negrita") and v is not None})
    dx = float((cambios or {}).get("dx", 0) or 0)
    dy = float((cambios or {}).get("dy", 0) or 0)
    color = o.get("color", (1, 0, 0))
    if isinstance(color, str):
        color = color_de_hex(color)
    tam = float(o.get("tamano", 20) or 20)
    r = p.rect  # la hoja tal como se ve (con su giro)
    lateral, y_arriba, y_abajo = 1.8 * CM, 0.80 * CM, r.height - 0.80 * CM
    fuente = o.get("fuente") or "Helvetica"
    archivo_letra = fuente if os.path.isfile(str(fuente)) else None
    nombre_fuente, letra = _preparar_fuente(None, fuente, bool(o.get("negrita")))

    def poner(x, y, texto):
        punto = pymupdf.Point(r.x0 + x + dx, r.y0 + y + dy) * p.derotation_matrix
        p.insert_text(punto, texto, fontsize=tam, color=color, fontname=nombre_fuente, fontfile=archivo_letra,
                      rotate=p.rotation)

    def ancho(texto):
        return letra.text_length(texto, fontsize=tam)

    tramos = o.get("tramos") or {}
    tr_izq = tramos.get("izq") or []
    tr_abajo_izq = tramos.get("abajo_izq") or []
    tr_der = tramos.get("der") or []
    tr_letras = tramos.get("letras") or []
    tr_extra = tramos.get("extra") or []
    et_izq = buscar_tramo(tr_izq, numero) if tr_izq else None
    et_abajo_izq = buscar_tramo(tr_abajo_izq, numero) if tr_abajo_izq else None
    et_der = buscar_tramo(tr_der, numero) if tr_der else None
    et_letras = buscar_tramo(tr_letras, numero) if tr_letras else None
    et_extra = buscar_tramo(tr_extra, numero) if tr_extra else None

    if o.get("izq_on") and (not tr_izq or et_izq is not None):
        texto = (f"{et_izq['texto'].strip()} {et_izq['numero']}".strip() if tr_izq
                 else (o.get("izq_texto") or "").strip())
        if texto:
            poner(lateral, y_arriba, texto)
    if o.get("abajo_izq_on") and (not tr_abajo_izq or et_abajo_izq is not None):
        texto = (f"{et_abajo_izq['texto'].strip()} {et_abajo_izq['numero']}".strip() if tr_abajo_izq
                 else (o.get("abajo_izq_texto") or "").strip())
        if texto:
            poner(lateral, y_abajo, texto)
    if o.get("der_on") and (not tr_der or et_der is not None):
        if tr_der:
            parte, num_der, total_der = (et_der["texto"] or "").strip(), et_der["numero"], et_der["total"]
        else:
            parte, num_der, total_der = texto_derecho_indexar(nombre_sin_ext, o), numero, total
        partes = [parte, f"{num_der}/{total_der}" if o.get("der_numeros", True) else ""]
        texto = " ".join(x for x in partes if x).strip()
        if texto:
            poner(r.width - lateral - ancho(texto), y_arriba, texto)
    if o.get("letras_on") and (not tr_letras or et_letras is not None):
        if tr_letras:
            prefijo, num_letras = (et_letras["texto"] or ""), et_letras["numero"]
        else:
            prefijo, num_letras = (o.get("letras_texto") or ""), numero
        # el número de hoja en letras, justo debajo de la leyenda de arriba a la derecha
        texto = f"{prefijo}{numero_a_letras(num_letras)}".strip()
        poner(r.width - lateral - ancho(texto), y_arriba + tam * 1.2, texto)
    if o.get("extra_on") and (not tr_extra or et_extra is not None):
        if tr_extra:
            num_extra, total_extra = et_extra["numero"], et_extra["total"]
        else:
            num_extra, total_extra = numero, total
        texto = formato_numeracion(o.get("extra_formato"), num_extra, total_extra)
        if o.get("extra_pos") == "bottom_center":
            x = (r.width - ancho(texto)) / 2
        else:
            x = r.width - lateral - ancho(texto)
        poner(x, y_abajo, texto)


def indexar(ruta, salida, opciones=None, clave=None, nombre=None, por_hoja=None):
    """Pone las leyendas en todas las hojas y guarda en 'salida'.
    nombre: nombre del archivo original (para tomar la parte del nombre)."""
    o = dict(INDEXAR_DEFECTO)
    o.update(opciones or {})
    nombre_sin_ext = os.path.splitext(os.path.basename(nombre or ruta))[0]
    doc = abrir(ruta, clave)
    total = doc.page_count
    for i in range(total):
        if i % 5 == 0:
            _paso(i, total, f"Hoja {i + 1} de {total}")
        _indexar_pagina(doc[i], i + 1, total, nombre_sin_ext, o, (por_hoja or {}).get(i))
    try:
        doc.subset_fonts()
    except Exception:
        pass
    return guardar(doc, salida)


def vista_previa_indexar(ruta, indice, ancho_px=420, clave=None, nombre=None, opciones=None, por_hoja=None):
    """Imagen PNG de una hoja con las leyendas, sin guardar nada (misma función que al guardar)."""
    o = dict(INDEXAR_DEFECTO)
    o.update(opciones or {})
    doc = abrir(ruta, clave)
    total = doc.page_count
    temp = pymupdf.open()
    temp.insert_pdf(doc, from_page=indice, to_page=indice)
    doc.close()
    _indexar_pagina(temp[0], indice + 1, total, os.path.splitext(os.path.basename(nombre or ruta))[0], o,
                    (por_hoja or {}).get(indice))
    png = renderizar(temp, 0, ancho_px)
    temp.close()
    return png


def ruta_dentro_de(ruta, carpeta):
    """True si 'ruta' está dentro de 'carpeta' (seguro entre discos distintos)."""
    try:
        ruta = os.path.normcase(os.path.abspath(ruta))
        carpeta = os.path.normcase(os.path.abspath(carpeta))
        return os.path.commonpath([ruta, carpeta]) == carpeta
    except ValueError:
        return False


# ------------------------------------------------- imágenes, firmas, sellos
def estampar_imagenes(ruta, salida, colocaciones, clave=None):
    """Pone imágenes (firmas/sellos) sobre las hojas.
    colocaciones: lista de dict {"pag": i, "rect": (x0,y0,x1,y1) en puntos como SE VE la hoja,
    "imagen": ruta de imagen}."""
    doc = abrir(ruta, clave)
    for n, c in enumerate(colocaciones):
        _paso(n, len(colocaciones), f"Firma {n + 1} de {len(colocaciones)}")
        p = doc[c["pag"]]
        r = pymupdf.Rect(c["rect"]) * p.derotation_matrix
        r.normalize()
        p.insert_image(r, filename=c["imagen"], keep_proportion=True, rotate=(-p.rotation) % 360,
                       overlay=True)
    return guardar(doc, salida)


def preparar_firma(ruta_imagen, quitar_fondo=True):
    """Convierte la imagen de una firma a PNG con fondo transparente (quita el blanco).
    Devuelve la ruta del PNG nuevo (en carpeta temporal)."""
    from PIL import Image, ImageOps
    img = ImageOps.exif_transpose(Image.open(ruta_imagen)).convert("RGBA")
    if quitar_fondo:
        datos = img.getdata()
        nuevos = []
        for r, g, b, a in datos:
            if r > 225 and g > 225 and b > 225:
                nuevos.append((255, 255, 255, 0))
            else:
                nuevos.append((r, g, b, a))
        img.putdata(nuevos)
        caja = img.getbbox()
        if caja:
            img = img.crop(caja)
    destino = os.path.join(tempfile.gettempdir(), f"motorpdf_firma_{os.getpid()}_{abs(hash(ruta_imagen))}.png")
    img.save(destino)
    return destino


# ------------------------------------------------------------------ recortar
def margenes_auto(doc, indice, umbral=245):
    """Busca el área con contenido de una hoja (quitando bordes blancos).
    Devuelve un rect en puntos como SE VE la hoja."""
    p = doc[indice]
    pix = p.get_pixmap(dpi=50, alpha=False, colorspace=pymupdf.csGRAY)
    w, h = pix.width, pix.height
    datos = pix.samples
    x0, y0, x1, y1 = w, h, -1, -1
    for y in range(h):
        fila = datos[y * pix.stride: y * pix.stride + w]
        for x in range(w):
            if fila[x] < umbral:
                if x < x0:
                    x0 = x
                if x > x1:
                    x1 = x
                if y < y0:
                    y0 = y
                y1 = y
    if x1 < 0:
        return pymupdf.Rect(p.rect)
    esc = p.rect.width / w
    pad = 6
    return pymupdf.Rect(max(0, x0 * esc - pad), max(0, y0 * esc - pad),
                        min(p.rect.width, (x1 + 1) * esc + pad), min(p.rect.height, (y1 + 1) * esc + pad))


def recortar(ruta, salida, recortes=None, auto=False, paginas=None, clave=None):
    """Recorta hojas. recortes: {indice: (x0,y0,x1,y1) como SE VE}. Un recorte con
    clave 'todas' se aplica a todas las hojas elegidas. auto=True: quita bordes blancos."""
    doc = abrir(ruta, clave)
    recortes = recortes or {}
    hojas = list(paginas if paginas is not None else range(doc.page_count))
    for n, i in enumerate(hojas):
        if n % 5 == 0:
            _paso(n, len(hojas), f"Hoja {n + 1} de {len(hojas)}")
        p = doc[i]
        if auto:
            visible = margenes_auto(doc, i)
        elif i in recortes:
            visible = pymupdf.Rect(recortes[i])
        elif "todas" in recortes:
            visible = pymupdf.Rect(recortes["todas"]) & p.rect
        else:
            continue
        real = visible * p.derotation_matrix
        real.normalize()
        real = real & p.mediabox
        if real.is_empty or real.width < 10 or real.height < 10:
            continue
        p.set_cropbox(real)
    return guardar(doc, salida)


# -------------------------------------------------------------- anotaciones
def anotar(ruta, salida, anotaciones, clave=None):
    """anotaciones: lista de dict con "tipo" y "pag" y:
      resaltar/subrayar/tachar: "rect" (zona como SE VE) -> marca las palabras dentro
      nota: "punto" (x,y), "texto"
      texto: "rect", "texto", "tamano"
      rectangulo: "rect"
      reemplazar: "buscar", "nuevo" (en la hoja 'pag', o todas si pag es None)
    Colores opcionales: "color" (r,g,b) 0..1."""
    doc = abrir(ruta, clave)
    for n, a in enumerate(anotaciones):
        _paso(n, len(anotaciones), f"Cambio {n + 1} de {len(anotaciones)}")
        tipo = a["tipo"]
        if tipo == "reemplazar":
            _reemplazar_texto(doc, a["buscar"], a["nuevo"], a.get("pag"))
            continue
        p = doc[a["pag"]]
        m = p.derotation_matrix
        color = a.get("color")
        if tipo in ("resaltar", "subrayar", "tachar"):
            zona = pymupdf.Rect(a["rect"]) * m
            zona.normalize()
            palabras = [pymupdf.Rect(w[:4]) for w in p.get_text("words") if pymupdf.Rect(w[:4]).intersects(zona)]
            quads = [r.quad for r in palabras] or [zona.quad]
            if tipo == "resaltar":
                an = p.add_highlight_annot(quads)
            elif tipo == "subrayar":
                an = p.add_underline_annot(quads)
            else:
                an = p.add_strikeout_annot(quads)
            if color:
                an.set_colors(stroke=color)
                an.update()
        elif tipo == "nota":
            punto = pymupdf.Point(a["punto"]) * m
            an = p.add_text_annot(punto, a.get("texto", ""), icon="Note")
            an.update()
        elif tipo == "texto":
            r = pymupdf.Rect(a["rect"]) * m
            r.normalize()
            an = p.add_freetext_annot(r, a.get("texto", ""), fontsize=a.get("tamano", 11),
                                      text_color=color or (0, 0, 0), fill_color=None,
                                      rotate=p.rotation)
            an.update()
        elif tipo == "rectangulo":
            r = pymupdf.Rect(a["rect"]) * m
            r.normalize()
            an = p.add_rect_annot(r)
            an.set_colors(stroke=color or (0.8, 0, 0))
            an.set_border(width=1.5)
            an.update()
    return guardar(doc, salida)


def _reemplazar_texto(doc, buscar, nuevo, pag=None):
    """Tapa el texto encontrado y escribe el nuevo encima (en el mismo lugar)."""
    if not buscar:
        return 0
    hechos = 0
    for p in (doc if pag is None else [doc[pag]]):
        zonas = p.search_for(buscar)
        if not zonas:
            continue
        info_txt = []
        for r in zonas:
            tam = max(6, min(r.height * 0.82, 30))
            info_txt.append((r, tam))
            p.add_redact_annot(r, fill=(1, 1, 1))
        p.apply_redactions(images=pymupdf.PDF_REDACT_IMAGE_NONE)
        for r, tam in info_txt:
            caja = pymupdf.Rect(r.x0, r.y0 - 1, max(r.x1, r.x0 + pymupdf.get_text_length(nuevo, "helv", tam) + 4), r.y1 + 3)
            p.insert_textbox(caja, nuevo, fontname="helv", fontsize=tam, rotate=p.rotation)
            hechos += 1
    return hechos


# ----------------------------------------------------------- formularios
TIPOS_CAMPO = {
    pymupdf.PDF_WIDGET_TYPE_TEXT: "texto",
    pymupdf.PDF_WIDGET_TYPE_CHECKBOX: "casilla",
    pymupdf.PDF_WIDGET_TYPE_RADIOBUTTON: "opcion",
    pymupdf.PDF_WIDGET_TYPE_COMBOBOX: "lista",
    pymupdf.PDF_WIDGET_TYPE_LISTBOX: "lista",
}


def listar_campos(ruta, clave=None):
    """Campos de un PDF tipo formulario: [{"nombre","tipo","valor","pag","opciones"}]."""
    doc = abrir(ruta, clave)
    campos = []
    for p in doc:
        for w in p.widgets() or []:
            tipo = TIPOS_CAMPO.get(w.field_type)
            if not tipo:
                continue
            opciones = list(w.choice_values or []) if tipo == "lista" else []
            if tipo == "opcion":
                opciones = [w.on_state() or "Sí"]
            campos.append({"nombre": w.field_name, "tipo": tipo, "valor": w.field_value,
                           "pag": p.number, "opciones": opciones, "xref": w.xref,
                           "etiqueta": w.field_label or w.field_name})
    doc.close()
    return campos


def llenar_formulario(ruta, salida, valores, aplanar=False, clave=None):
    """valores: {xref: valor}. Casillas: True/False. aplanar=True: ya no se pueden editar."""
    doc = abrir(ruta, clave)
    for n, p in enumerate(doc):
        _paso(n, doc.page_count, f"Hoja {n + 1} de {doc.page_count}")
        for w in p.widgets() or []:
            if w.xref not in valores:
                continue
            v = valores[w.xref]
            tipo = TIPOS_CAMPO.get(w.field_type)
            if tipo in ("casilla", "opcion"):
                w.field_value = (w.on_state() or True) if v else "Off"
            else:
                w.field_value = "" if v is None else str(v)
            w.update()
    if aplanar:
        try:
            doc.bake(annots=False, widgets=True)
        except Exception:
            pass
    return guardar(doc, salida)


# ------------------------------------------------------- propiedades
CAMPOS_META = ["title", "author", "subject", "keywords", "creator", "producer"]


def leer_propiedades(ruta, clave=None):
    doc = abrir(ruta, clave)
    meta = dict(doc.metadata or {})
    datos = {k: meta.get(k, "") or "" for k in CAMPOS_META}
    datos["creationDate"] = meta.get("creationDate", "")
    datos["modDate"] = meta.get("modDate", "")
    datos["hojas"] = doc.page_count
    datos["version"] = meta.get("format", "")
    datos["cifrado"] = meta.get("encryption") or ""
    datos["adjuntos"] = doc.embfile_count()
    datos["javascript"] = _tiene_javascript(doc)
    doc.close()
    datos["peso"] = os.path.getsize(ruta)
    return datos


def _tiene_javascript(doc):
    try:
        for x in range(1, doc.xref_length()):
            if "/JavaScript" in (doc.xref_object(x, compressed=True) or "") or "/JS" in (doc.xref_object(x, compressed=True) or ""):
                return True
    except Exception:
        pass
    return False


def guardar_propiedades(ruta, salida, valores, clave=None):
    doc = abrir(ruta, clave)
    meta = dict(doc.metadata or {})
    for k in CAMPOS_META:
        if k in valores:
            meta[k] = valores[k]
    doc.set_metadata({k: v for k, v in meta.items() if k in CAMPOS_META + ["creationDate", "modDate"]})
    return guardar(doc, salida)


def limpiar_datos_ocultos(ruta, salida, clave=None):
    """Borra autor, programa, fechas, comentarios ocultos, adjuntos y código del PDF."""
    doc = abrir(ruta, clave)
    try:
        doc.scrub(attached_files=True, clean_pages=True, embedded_files=True, hidden_text=False,
                  javascript=True, metadata=True, redactions=False, remove_links=False,
                  reset_fields=False, reset_responses=True, thumbnails=True, xml_metadata=True)
    except Exception:
        doc.set_metadata({})
        doc.del_xml_metadata()
    return guardar(doc, salida)


# ------------------------------------------------------------- OCR y texto
def tiene_texto(doc, indice):
    return len(doc[indice].get_text("text").strip()) > 15


def carpeta_tessdata():
    """Dónde están los idiomas del OCR (dentro del .exe o instalados)."""
    import sys
    candidatos = []
    base = getattr(sys, "_MEIPASS", None)
    if base:
        candidatos.append(os.path.join(base, "tesseract", "tessdata"))
    candidatos.append(os.path.join(os.path.dirname(os.path.abspath(__file__)), "tesseract", "tessdata"))
    if os.environ.get("TESSDATA_PREFIX"):
        candidatos.append(os.environ["TESSDATA_PREFIX"])
    candidatos += [r"C:\Program Files\Tesseract-OCR\tessdata", "/usr/share/tesseract-ocr/5/tessdata",
                   "/usr/share/tesseract-ocr/4.00/tessdata"]
    for c in candidatos:
        if os.path.isdir(c) and any(f.endswith(".traineddata") for f in os.listdir(c)):
            return c
    return None


def ocr_disponible():
    return carpeta_tessdata() is not None


def ocr(ruta, salida, idiomas="spa+eng", dpi=250, solo_sin_texto=True, progreso=None,
        cancelar=None, clave=None):
    """Hace buscable un PDF escaneado. Las hojas que ya tienen texto se dejan igual.
    Devuelve (salida, hojas_procesadas)."""
    tess = carpeta_tessdata()
    if not tess:
        raise RuntimeError("No se encontró el lector de texto (OCR) en este programa.")
    doc = abrir(ruta, clave)
    nuevo = pymupdf.open()
    hechas = 0
    for i in range(doc.page_count):
        if cancelar is not None and cancelar.is_set():
            break
        if solo_sin_texto and tiene_texto(doc, i):
            nuevo.insert_pdf(doc, from_page=i, to_page=i)
        else:
            p = doc[i]
            pix = p.get_pixmap(dpi=dpi, alpha=False)
            datos = pix.pdfocr_tobytes(compress=True, language=idiomas, tessdata=tess)
            hoja = pymupdf.open("pdf", datos)
            # mantener el tamaño original de la hoja
            pag = nuevo.new_page(width=p.rect.width, height=p.rect.height)
            pag.show_pdf_page(pag.rect, hoja, 0)
            hoja.close()
            hechas += 1
        if progreso:
            progreso(i + 1, doc.page_count)
    doc.close()
    guardar(nuevo, salida)
    return salida, hechas


def extraer_texto(ruta, salida_txt, usar_ocr=True, idiomas="spa+eng", clave=None, progreso=None):
    """Saca todo el texto a un .txt (con OCR en las hojas escaneadas, si se puede)."""
    doc = abrir(ruta, clave)
    tess = carpeta_tessdata() if usar_ocr else None
    partes = []
    for i, p in enumerate(doc):
        txt = p.get_text("text")
        if tess and len(txt.strip()) < 15:
            try:
                tp = p.get_textpage_ocr(language=idiomas, dpi=250, full=True, tessdata=tess)
                txt = p.get_text("text", textpage=tp)
            except Exception:
                pass
        partes.append(f"===== Hoja {i + 1} =====\n{txt.strip()}\n")
        if progreso:
            progreso(i + 1, doc.page_count)
    doc.close()
    os.makedirs(os.path.dirname(os.path.abspath(salida_txt)), exist_ok=True)
    with open(salida_txt, "w", encoding="utf-8") as f:
        f.write("\n".join(partes))
    return salida_txt


def textos_por_hoja(ruta, clave=None, usar_ocr=False, idiomas="spa+eng", progreso=None):
    doc = abrir(ruta, clave)
    tess = carpeta_tessdata() if usar_ocr else None
    textos = []
    total = doc.page_count
    for n, p in enumerate(doc):
        if progreso and n % 5 == 0:
            progreso(n, total, f"Leyendo hoja {n + 1} de {total}")
        t = p.get_text("text")
        if tess and len(t.strip()) < 15:
            try:
                tp = p.get_textpage_ocr(language=idiomas, dpi=200, full=True, tessdata=tess)
                t = p.get_text("text", textpage=tp)
            except Exception:
                pass
        textos.append(t)
    doc.close()
    return textos


# ------------------------------------------------------ separar por texto
PATRONES = {
    "rtn": r"\b\d{4}[- ]?\d{4}[- ]?\d{6}\b",  # RTN de Honduras: 14 dígitos (con o sin guiones)
}


def planificar_separacion(ruta, buscar, es_patron=False, clave=None, usar_ocr=False, progreso=None):
    """Recorre las hojas y arma grupos: cada vez que aparece un texto NUEVO, empieza otro
    archivo. Las hojas sin el texto se quedan con el grupo anterior.
    Devuelve [(nombre, [índices])]."""
    textos = textos_por_hoja(ruta, clave, usar_ocr, progreso=progreso)
    if es_patron:
        regex = re.compile(PATRONES.get(buscar, buscar))
    else:
        regex = None
    grupos = []
    for i, t in enumerate(textos):
        encontrado = None
        if regex is not None:
            m = regex.search(t)
            if m:
                encontrado = re.sub(r"[- ]", "", m.group(0)) if buscar == "rtn" else m.group(0)
        else:
            # texto fijo: cada aparición inicia un archivo; el nombre es la línea donde aparece
            for linea in t.splitlines():
                if buscar.lower() in linea.lower():
                    encontrado = linea.strip()
                    break
        if encontrado and (not grupos or grupos[-1][0] != encontrado or regex is None):
            grupos.append([encontrado, [i]])
        elif grupos:
            grupos[-1][1].append(i)
        else:
            grupos.append(["Sin_texto_inicial", [i]])
    return [(g[0], g[1]) for g in grupos]


def separar_por_texto(ruta, carpeta, plan, clave=None):
    """Guarda cada grupo del plan con el nombre del texto encontrado."""
    pdf = abrir_rapido(ruta, clave)
    salidas = []
    usados = {}
    try:
        for k, (nombre, paginas) in enumerate(plan):
            _paso(k, len(plan), f"Archivo {k + 1} de {len(plan)}")
            limpio = limpiar_nombre(nombre)
            usados[limpio] = usados.get(limpio, 0) + 1
            if usados[limpio] > 1:
                limpio = f"{limpio}_{usados[limpio]}"
            salidas.append(guardar_paginas(pdf, paginas, os.path.join(carpeta, limpio + ".pdf")))
    finally:
        pdf.close()
    return salidas


# -------------------------------------------------------------- comparar
_RX_RTN = re.compile(r"^\d{4}-?\d{4}-?\d{5,6}$|^\d{14}$")
_RX_FECHA = re.compile(r"^\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4}$|^\d{4}-\d{2}-\d{2}$")
_RX_MONTO = re.compile(r"^(L\.?|\$|USD|HNL)?\s*-?\(?\d{1,3}([,.]\d{3})*([.,]\d{1,2})?\)?$|^(L\.?|\$)\s*\d")
_MESES = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "setiembre",
          "octubre", "noviembre", "diciembre", "january", "february", "march", "april", "may", "june", "july",
          "august", "september", "october", "november", "december"}


def tipo_dato(palabras):
    """Qué clase de dato cambió: 'rtn', 'fecha', 'monto', 'numero' o None (texto)."""
    tipos = set()
    for w in palabras:
        limpio = w.strip(".,;:()[]\"'")
        if not limpio:
            continue
        if _RX_RTN.match(limpio):
            tipos.add("rtn")
        elif _RX_FECHA.match(limpio) or limpio.lower() in _MESES:
            tipos.add("fecha")
        elif _RX_MONTO.match(limpio) and any(c.isdigit() for c in limpio):
            tipos.add("monto" if any(c in limpio for c in ",.$L") else "numero")
        elif any(c.isdigit() for c in limpio):
            tipos.add("numero")
    for t in ("rtn", "fecha", "monto", "numero"):
        if t in tipos:
            return t
    return None


def _cajas_visibles(pagina, rects):
    """Rectángulos de palabras -> rectángulos como se VE la hoja (si está girada)."""
    m = pagina.rotation_matrix
    salida = []
    for r in rects:
        v = pymupdf.Rect(r) * m
        v.normalize()
        salida.append(tuple(v))
    return salida


def _unir_cajas(cajas, tolerancia=3):
    """Junta las palabras seguidas del mismo renglón en un solo rectángulo."""
    res = []
    for c in cajas:
        if res and abs(res[-1][1] - c[1]) < tolerancia and abs(res[-1][3] - c[3]) < tolerancia and c[0] - res[-1][2] < 12:
            x0, y0, x1, y1 = res[-1]
            res[-1] = (min(x0, c[0]), min(y0, c[1]), max(x1, c[2]), max(y1, c[3]))
        else:
            res.append(tuple(c))
    return res


def comparar_datos(ruta_a, ruta_b, clave_a=None, clave_b=None, progreso=None, cancelar=None):
    """Compara el texto de dos PDF sin guardar nada.
    Primero empareja las hojas (si se agregó o quitó una hoja, las demás se siguen
    comparando con su pareja correcta) y luego compara palabra por palabra solo las
    hojas que cambiaron (así es rápido aunque el PDF tenga cientos de hojas).
    Devuelve un dict con: parejas [(i_a o None, i_b o None)], cambios [...], resumen."""
    a = abrir(ruta_a, clave_a)
    b = abrir(ruta_b, clave_b)
    try:
        na, nb = a.page_count, b.page_count
        total = na + nb
        palabras_a, palabras_b = [], []
        for k, p in enumerate(a):
            _revisar_cancelar(cancelar)
            if k % 10 == 0:
                _avisar(progreso, k, total, "Leyendo el primer PDF…")
            palabras_a.append(p.get_text("words", sort=True))
        for k, p in enumerate(b):
            _revisar_cancelar(cancelar)
            if k % 10 == 0:
                _avisar(progreso, na + k, total, "Leyendo el segundo PDF…")
            palabras_b.append(p.get_text("words", sort=True))
        rot_a = [a[i] for i in range(na)]
        rot_b = [b[i] for i in range(nb)]
        texto_a = [" ".join(w[4] for w in ws) for ws in palabras_a]
        texto_b = [" ".join(w[4] for w in ws) for ws in palabras_b]
        # 1) emparejar hojas
        sm = difflib.SequenceMatcher(None, texto_a, texto_b, autojunk=False)
        parejas = []
        bloques = []  # (lista de hojas a, lista de hojas b) que hay que comparar palabra por palabra
        for op, a0, a1, b0, b1 in sm.get_opcodes():
            if op == "equal":
                parejas += [(a0 + k, b0 + k) for k in range(a1 - a0)]
                continue
            n = max(a1 - a0, b1 - b0)
            for k in range(n):
                parejas.append((a0 + k if a0 + k < a1 else None, b0 + k if b0 + k < b1 else None))
            bloques.append((list(range(a0, a1)), list(range(b0, b1))))
        # 2) palabra por palabra en los bloques que cambiaron
        cambios = []
        quitadas = agregadas = 0
        for nb_k, (hojas_a, hojas_b) in enumerate(bloques):
            _revisar_cancelar(cancelar)
            _avisar(progreso, nb_k, max(1, len(bloques)), "Buscando diferencias…")
            pa = [(i, w) for i in hojas_a for w in palabras_a[i]]
            pb = [(i, w) for i in hojas_b for w in palabras_b[i]]
            smw = difflib.SequenceMatcher(None, [w[1][4] for w in pa], [w[1][4] for w in pb], autojunk=False)
            for op, a0, a1, b0, b1 in smw.get_opcodes():
                if op == "equal":
                    continue
                pal_a = [pa[k][1][4] for k in range(a0, a1)]
                pal_b = [pb[k][1][4] for k in range(b0, b1)]
                quitadas += len(pal_a)
                agregadas += len(pal_b)
                cajas_a, cajas_b = {}, {}
                for k in range(a0, a1):
                    cajas_a.setdefault(pa[k][0], []).append(pa[k][1][:4])
                for k in range(b0, b1):
                    cajas_b.setdefault(pb[k][0], []).append(pb[k][1][:4])
                # hoja de referencia: donde está el cambio en cada PDF (o la vecina si no tiene palabras)
                # hoja donde está el cambio; si en un PDF no hay nada (solo se agregó o quitó),
                # se usa la hoja pareja (se completa más abajo)
                hoja_a = pa[a0][0] if a0 < a1 else None
                hoja_b = pb[b0][0] if b0 < b1 else None
                cambios.append({
                    "tipo": {"replace": "cambio", "delete": "quitado", "insert": "agregado"}[op],
                    "hoja_a": hoja_a, "hoja_b": hoja_b,
                    "cajas_a": {i: _unir_cajas(_cajas_visibles(rot_a[i], r)) for i, r in cajas_a.items()},
                    "cajas_b": {i: _unir_cajas(_cajas_visibles(rot_b[i], r)) for i, r in cajas_b.items()},
                    "antes": " ".join(pal_a)[:300], "despues": " ".join(pal_b)[:300],
                    "dato": tipo_dato(pal_a + pal_b),
                })
        # cambios que son una hoja entera nueva o quitada
        nuevas_b = {ib for ia, ib in parejas if ia is None}
        quitadas_a = {ia for ia, ib in parejas if ib is None}
        for c in cambios:
            if c["tipo"] == "agregado" and c["cajas_b"] and set(c["cajas_b"]) <= nuevas_b:
                c["tipo"], c["dato"] = "hoja_agregada", None
            elif c["tipo"] == "quitado" and c["cajas_a"] and set(c["cajas_a"]) <= quitadas_a:
                c["tipo"], c["dato"] = "hoja_quitada", None
        # hojas enteras agregadas o quitadas (sin texto, ej. escaneadas) también cuentan como cambio
        con_texto_a = {c["hoja_a"] for c in cambios} | {i for c in cambios for i in c["cajas_a"]}
        con_texto_b = {c["hoja_b"] for c in cambios} | {i for c in cambios for i in c["cajas_b"]}
        for ia, ib in parejas:
            if ia is None and ib not in con_texto_b:
                cambios.append({"tipo": "hoja_agregada", "hoja_a": None, "hoja_b": ib, "cajas_a": {}, "cajas_b": {},
                                "antes": "", "despues": "", "dato": None})
            elif ib is None and ia not in con_texto_a:
                cambios.append({"tipo": "hoja_quitada", "hoja_a": ia, "hoja_b": None, "cajas_a": {}, "cajas_b": {},
                                "antes": "", "despues": "", "dato": None})
        # ordenar por la pareja donde se ven
        indice_b = {ib: k for k, (ia, ib) in enumerate(parejas) if ib is not None}
        indice_a = {ia: k for k, (ia, ib) in enumerate(parejas) if ia is not None}
        for c in cambios:
            c["pareja"] = indice_b.get(c["hoja_b"], indice_a.get(c["hoja_a"], 0))
            # hoja que se mira en el otro PDF: la de su pareja
            ia, ib = parejas[c["pareja"]]
            if c["hoja_a"] is None:
                c["hoja_a"] = ia
            if c["hoja_b"] is None:
                c["hoja_b"] = ib
        cambios.sort(key=lambda c: (c["pareja"], min([r[1] for v in c["cajas_b"].values() for r in v] or
                                                      [r[1] for v in c["cajas_a"].values() for r in v] or [0])))
        for n, c in enumerate(cambios):
            c["id"] = n
        por_pareja = {}
        for c in cambios:
            por_pareja[c["pareja"]] = por_pareja.get(c["pareja"], 0) + 1
        resumen = {"hojas_a": na, "hojas_b": nb, "cambios": len(cambios), "quitadas": quitadas,
                   "agregadas": agregadas, "datos": sum(1 for c in cambios if c["dato"]),
                   "hojas_con_cambios": len(por_pareja), "iguales": not cambios,
                   "hojas_agregadas": sum(1 for ia, ib in parejas if ia is None),
                   "hojas_quitadas": sum(1 for ia, ib in parejas if ib is None)}
        _avisar(progreso, 1, 1, "")
        return {"parejas": parejas, "cambios": cambios, "por_pareja": por_pareja, "resumen": resumen,
                "ruta_a": ruta_a, "ruta_b": ruta_b}
    finally:
        a.close()
        b.close()


NOMBRES_DATO = {"rtn": "RTN", "fecha": "Fecha", "monto": "Monto", "numero": "Número"}
NOMBRES_TIPO = {"cambio": "Cambió", "quitado": "Se quitó", "agregado": "Se agregó",
                "hoja_agregada": "Hoja nueva", "hoja_quitada": "Hoja quitada"}


def informe_comparacion(datos, salida, clave_a=None, clave_b=None, solo_cambios=False, tr=None, progreso=None):
    """PDF con portada de resumen, lista de cambios y las hojas lado a lado
    (rojo = antes, verde = ahora). tr = función para traducir textos."""
    tr = tr or (lambda x: x)
    a = abrir(datos["ruta_a"], clave_a)
    b = abrir(datos["ruta_b"], clave_b)
    r = datos["resumen"]
    informe = pymupdf.open()
    ROJO, VERDE, GRIS, AZUL = (0.8, 0.1, 0.1), (0.05, 0.5, 0.2), (0.4, 0.43, 0.48), (0.1, 0.3, 0.75)

    def texto(pag, x, y, t, tam=10, color=(0.1, 0.1, 0.15), negrita=False):
        pag.insert_text((x, y), t, fontsize=tam, color=color, fontname="hebo" if negrita else "helv")

    # portada
    pag = informe.new_page(width=612, height=792)
    texto(pag, 50, 70, tr("Informe de comparación"), 22, AZUL, True)
    texto(pag, 50, 100, f"{tr('Antes')}: {os.path.basename(datos['ruta_a'])}  ({r['hojas_a']} {tr('hojas')})", 10, ROJO)
    texto(pag, 50, 116, f"{tr('Ahora')}: {os.path.basename(datos['ruta_b'])}  ({r['hojas_b']} {tr('hojas')})", 10, VERDE)
    tarjetas = [(tr("Cambios"), r["cambios"]), (tr("Hojas con cambios"), r["hojas_con_cambios"]),
                (tr("Palabras quitadas"), r["quitadas"]), (tr("Palabras agregadas"), r["agregadas"]),
                (tr("Números, montos y fechas"), r["datos"]),
                (tr("Hojas nuevas / quitadas"), f"{r['hojas_agregadas']} / {r['hojas_quitadas']}")]
    for k, (nombre, valor) in enumerate(tarjetas):
        x, y = 50 + (k % 3) * 172, 145 + (k // 3) * 78
        pag.draw_rect(pymupdf.Rect(x, y, x + 160, y + 66), color=(0.85, 0.87, 0.9), fill=(0.96, 0.97, 0.99), width=0.8)
        texto(pag, x + 12, y + 34, str(valor), 22, AZUL, True)
        texto(pag, x + 12, y + 54, nombre, 8.5, GRIS)
    y = 320
    texto(pag, 50, y, tr("Lista de cambios"), 13, (0.1, 0.1, 0.15), True)
    y += 20

    def renglones(t, ancho_max, tam):
        palabras, lineas, actual = t.split(), [], ""
        for w in palabras:
            prueba = (actual + " " + w).strip()
            if pymupdf.get_text_length(prueba, fontsize=tam) > ancho_max and actual:
                lineas.append(actual)
                actual = w
            else:
                actual = prueba
        if actual:
            lineas.append(actual)
        return lineas[:4] or [""]

    for c in datos["cambios"]:
        la = renglones(c["antes"], 220, 8)
        lb = renglones(c["despues"], 220, 8)
        alto = 12 + 10 * max(len(la), len(lb))
        if y + alto > 760:
            pag = informe.new_page(width=612, height=792)
            y = 50
        ia, ib = c["hoja_a"], c["hoja_b"]
        hoja = f"{tr('Hoja')} {(ib + 1) if ib is not None else (ia + 1)}"
        texto(pag, 50, y + 9, hoja, 8, GRIS, True)
        etiqueta = tr(NOMBRES_TIPO[c["tipo"]]) + (f" · {tr(NOMBRES_DATO[c['dato']])}" if c["dato"] else "")
        texto(pag, 50, y + 19, etiqueta, 7, AZUL if c["dato"] else GRIS)
        for k, linea in enumerate(la):
            texto(pag, 130, y + 9 + 10 * k, linea, 8, ROJO)
        for k, linea in enumerate(lb):
            texto(pag, 360, y + 9 + 10 * k, linea, 8, VERDE)
        y += alto
        pag.draw_line((50, y - 3), (562, y - 3), color=(0.9, 0.91, 0.93), width=0.5)

    # hojas lado a lado
    marcas_a, marcas_b = {}, {}
    for c in datos["cambios"]:
        for i, cajas in c["cajas_a"].items():
            marcas_a.setdefault(i, []).extend(cajas)
        for i, cajas in c["cajas_b"].items():
            marcas_b.setdefault(i, []).extend(cajas)
    parejas = datos["parejas"]
    elegidas = [k for k in range(len(parejas)) if not solo_cambios or k in datos["por_pareja"]]
    for n, k in enumerate(elegidas):
        _avisar(progreso, n, len(elegidas), "")
        ia, ib = parejas[k]
        ra = a[ia].rect if ia is not None else pymupdf.Rect(0, 0, 612, 792)
        rb = b[ib].rect if ib is not None else pymupdf.Rect(0, 0, 612, 792)
        alto = max(ra.height, rb.height) + 30
        pag = informe.new_page(width=ra.width + rb.width + 30, height=alto)
        izq = pymupdf.Rect(5, 25, 5 + ra.width, 25 + ra.height)
        der = pymupdf.Rect(ra.width + 25, 25, ra.width + 25 + rb.width, 25 + rb.height)
        if ia is not None:
            texto(pag, 10, 17, f"{tr('Antes')} — {tr('hoja')} {ia + 1}", 9, ROJO, True)
            pag.show_pdf_page(izq, a, ia)
            for x0, y0, x1, y1 in marcas_a.get(ia, []):
                pag.draw_rect(pymupdf.Rect(x0 + 5, y0 + 25, x1 + 5, y1 + 25), color=None, fill=(1, 0.3, 0.3),
                              fill_opacity=0.3)
        else:
            texto(pag, 10, 17, tr("(no existe en el primer PDF)"), 9, GRIS)
        if ib is not None:
            texto(pag, ra.width + 30, 17, f"{tr('Ahora')} — {tr('hoja')} {ib + 1}", 9, VERDE, True)
            pag.show_pdf_page(der, b, ib)
            for x0, y0, x1, y1 in marcas_b.get(ib, []):
                pag.draw_rect(pymupdf.Rect(x0 + der.x0, y0 + 25, x1 + der.x0, y1 + 25), color=None,
                              fill=(0.2, 0.8, 0.3), fill_opacity=0.3)
        else:
            texto(pag, ra.width + 30, 17, tr("(se quitó en el segundo PDF)"), 9, GRIS)
        pag.draw_line((ra.width + 15, 0), (ra.width + 15, alto), color=(0.6, 0.6, 0.6), width=0.6)
    a.close()
    b.close()
    guardar(informe, salida)
    return salida


def excel_comparacion(datos, salida, tr=None):
    """Lista de cambios en Excel (para filtrar y revisar)."""
    from openpyxl import Workbook
    from openpyxl.styles import Font, PatternFill, Alignment
    tr = tr or (lambda x: x)
    libro = Workbook()
    h = libro.active
    h.title = tr("Cambios")[:30]
    titulos = ["#", tr("Hoja antes"), tr("Hoja ahora"), tr("Qué pasó"), tr("Tipo de dato"), tr("Antes"), tr("Ahora")]
    h.append(titulos)
    for celda in h[1]:
        celda.font = Font(bold=True, color="FFFFFF")
        celda.fill = PatternFill("solid", fgColor="2563EB")
    rojo, verde = PatternFill("solid", fgColor="FDE2E2"), PatternFill("solid", fgColor="DCFCE7")
    for c in datos["cambios"]:
        if c["id"] % 50 == 0:
            _paso(c["id"], len(datos["cambios"]), "")
        h.append([c["id"] + 1, (c["hoja_a"] + 1) if c["hoja_a"] is not None else "",
                  (c["hoja_b"] + 1) if c["hoja_b"] is not None else "", tr(NOMBRES_TIPO[c["tipo"]]),
                  tr(NOMBRES_DATO[c["dato"]]) if c["dato"] else "", c["antes"], c["despues"]])
        fila = h.max_row
        if c["antes"]:
            h.cell(row=fila, column=6).fill = rojo
        if c["despues"]:
            h.cell(row=fila, column=7).fill = verde
        for col in (6, 7):
            h.cell(row=fila, column=col).alignment = Alignment(wrap_text=True, vertical="top")
    for col, ancho in zip("ABCDEFG", (6, 11, 11, 14, 13, 60, 60)):
        h.column_dimensions[col].width = ancho
    h.freeze_panes = "A2"
    h.auto_filter.ref = h.dimensions
    os.makedirs(os.path.dirname(os.path.abspath(salida)), exist_ok=True)
    libro.save(salida)
    return salida


def comparar(ruta_a, ruta_b, salida, clave_a=None, clave_b=None):
    """Compatibilidad: compara y guarda el informe. Devuelve (salida, resumen)."""
    datos = comparar_datos(ruta_a, ruta_b, clave_a, clave_b)
    informe_comparacion(datos, salida, clave_a, clave_b)
    r = datos["resumen"]
    return salida, {"quitadas": r["quitadas"], "agregadas": r["agregadas"], "iguales": r["iguales"],
                    "cambios": [{"hoja": (c["hoja_b"] or 0) + 1, "tipo": c["tipo"], "antes": c["antes"],
                                 "despues": c["despues"]} for c in datos["cambios"]]}


# -------------------------------------------------------------- convertir
EXT_IMAGEN = (".jpg", ".jpeg", ".png", ".bmp", ".tif", ".tiff", ".gif", ".webp")
TAMANOS_HOJA = {"carta": (612, 792), "oficio": (612, 1008), "a4": (595, 842)}


def imagenes_a_pdf(rutas, salida, tamano="original", margen=20, modo="color"):
    """Une imágenes en un PDF. tamano: 'original', 'carta', 'oficio', 'a4'.
    modo: 'color', 'gris', 'bn' (blanco y negro)."""
    from PIL import Image, ImageOps
    nuevo = pymupdf.open()
    for n, ruta in enumerate(rutas):
        _paso(n, len(rutas), f"Imagen {n + 1} de {len(rutas)}")
        img = ImageOps.exif_transpose(Image.open(ruta))
        img = _aplicar_modo(img, modo)
        buf = io.BytesIO()
        if img.mode == "1" or modo == "bn":
            img.convert("L").save(buf, format="PNG", optimize=True)
        else:
            img.convert("RGB").save(buf, format="JPEG", quality=88)
        datos = buf.getvalue()
        if tamano == "original":
            ancho, alto = img.size[0] * 72 / 150, img.size[1] * 72 / 150
            pag = nuevo.new_page(width=ancho, height=alto)
            pag.insert_image(pag.rect, stream=datos)
        else:
            w, h = TAMANOS_HOJA.get(tamano, TAMANOS_HOJA["carta"])
            if img.size[0] > img.size[1]:
                w, h = h, w
            pag = nuevo.new_page(width=w, height=h)
            pag.insert_image(pymupdf.Rect(margen, margen, w - margen, h - margen), stream=datos,
                             keep_proportion=True)
    return guardar(nuevo, salida)


def _aplicar_modo(img, modo):
    from PIL import ImageOps
    if modo == "gris":
        return ImageOps.autocontrast(img.convert("L"), cutoff=1)
    if modo == "bn":
        g = ImageOps.autocontrast(img.convert("L"), cutoff=2)
        return g.point(lambda v: 255 if v > 160 else 0, mode="L")
    return img.convert("RGB")


def recorte_documento(img):
    """Busca el papel dentro de una foto (zona clara distinta del fondo) y devuelve la caja."""
    from PIL import ImageFilter, ImageOps
    peq = img.convert("L")
    escala = 600 / max(peq.size)
    peq = peq.resize((max(1, int(peq.width * escala)), max(1, int(peq.height * escala))))
    peq = peq.filter(ImageFilter.GaussianBlur(3))
    peq = ImageOps.autocontrast(peq, cutoff=2)
    # umbral de Otsu sencillo
    hist = peq.histogram()
    total = sum(hist)
    suma_total = sum(i * h for i, h in enumerate(hist))
    suma_b = peso_b = 0
    mejor, umbral = 0, 128
    for i in range(256):
        peso_b += hist[i]
        if peso_b == 0:
            continue
        peso_f = total - peso_b
        if peso_f == 0:
            break
        suma_b += i * hist[i]
        mb = suma_b / peso_b
        mf = (suma_total - suma_b) / peso_f
        var = peso_b * peso_f * (mb - mf) ** 2
        if var > mejor:
            mejor, umbral = var, i
    mascara = peq.point(lambda v: 255 if v > umbral else 0)
    caja = mascara.getbbox()
    if not caja:
        return None
    x0, y0, x1, y1 = [int(v / escala) for v in caja]
    area = (x1 - x0) * (y1 - y0)
    if area < 0.25 * img.width * img.height:
        return None  # no parece un papel; mejor no recortar
    return (x0, y0, x1, y1)


def escanear_a_pdf(rutas, salida, modo="gris", auto_recorte=True, tamano="carta"):
    """Fotos del celular -> PDF que parece escaneado (recorte del papel + gris o blanco y negro)."""
    from PIL import Image, ImageOps
    temporales = []
    try:
        for n, ruta in enumerate(rutas):
            _paso(n, len(rutas), f"Imagen {n + 1} de {len(rutas)}")
            img = ImageOps.exif_transpose(Image.open(ruta)).convert("RGB")
            if auto_recorte:
                caja = recorte_documento(img)
                if caja:
                    img = img.crop(caja)
            tmp = os.path.join(tempfile.gettempdir(), f"motorpdf_scan_{os.getpid()}_{len(temporales)}.png")
            img.save(tmp)
            temporales.append(tmp)
        return imagenes_a_pdf(temporales, salida, tamano=tamano, margen=0, modo=modo)
    finally:
        for t in temporales:
            try:
                os.remove(t)
            except OSError:
                pass


def pdf_a_imagenes(ruta, carpeta, formato="png", dpi=150, paginas=None, base=None, clave=None):
    doc = abrir(ruta, clave)
    base = base or nombre_base(ruta)
    salidas = []
    os.makedirs(carpeta, exist_ok=True)
    hojas = list(paginas if paginas is not None else range(doc.page_count))
    for n, i in enumerate(hojas):
        _paso(n, len(hojas), f"Hoja {n + 1} de {len(hojas)}")
        pix = doc[i].get_pixmap(dpi=dpi, alpha=False)
        destino = os.path.join(carpeta, f"{base}_hoja_{i + 1:03d}.{formato}")
        if formato in ("jpg", "jpeg"):
            pix.save(destino, jpg_quality=88)
        else:
            pix.save(destino)
        salidas.append(destino)
    doc.close()
    return salidas


def pdf_a_word(ruta, salida, clave=None, modo="rapido", paginas=None, progreso=None, cancelar=None):
    """PDF -> Word editable.
    modo "rapido": lo hace el programa mismo (segundos), con textos, tablas e imágenes.
    modo "exacto": usa el Word de la computadora (más fiel al diseño, pero más lento).
    paginas: lista de índices (None = todas). progreso(hechos, total, texto)."""
    os.makedirs(os.path.dirname(os.path.abspath(salida)), exist_ok=True)
    if modo == "exacto" and os.name == "nt":
        return _pdf_a_word_exacto(ruta, salida, clave, paginas, progreso, cancelar)
    return _pdf_a_word_rapido(ruta, salida, clave, paginas, progreso, cancelar)


def _avisar(progreso, hechos, total, texto=""):
    if progreso:
        try:
            progreso(hechos, total, texto)
        except Exception:
            pass


def _revisar_cancelar(cancelar):
    if cancelar is not None and cancelar.is_set():
        raise Cancelado()


def _pdf_a_word_rapido(ruta, salida, clave, paginas, progreso, cancelar):
    from docx import Document
    from docx.enum.section import WD_ORIENT
    from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK
    from docx.shared import Pt, RGBColor, Emu
    import io

    doc = abrir(ruta, clave)
    elegidas = list(paginas) if paginas is not None else list(range(doc.page_count))
    word = Document()
    estilo = word.styles["Normal"]
    estilo.paragraph_format.space_after = Pt(0)
    estilo.paragraph_format.space_before = Pt(0)
    seccion = word.sections[0]
    total = len(elegidas)

    def ajustar_seccion(sec, pagina):
        r = pagina.rect
        sec.page_width, sec.page_height = Emu(int(r.width * 12700)), Emu(int(r.height * 12700))
        sec.orientation = WD_ORIENT.LANDSCAPE if r.width > r.height else WD_ORIENT.PORTRAIT
        m = Emu(int(36 * 12700))
        sec.left_margin = sec.right_margin = sec.top_margin = sec.bottom_margin = m

    def color_rgb(c):
        return RGBColor((c >> 16) & 255, (c >> 8) & 255, c & 255)

    def dentro(bbox, cajas):
        x0, y0, x1, y1 = bbox
        cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
        return any(c.x0 - 2 <= cx <= c.x1 + 2 and c.y0 - 2 <= cy <= c.y1 + 2 for c in cajas)

    for n, i in enumerate(elegidas):
        _revisar_cancelar(cancelar)
        _avisar(progreso, n, total, f"Convirtiendo hoja {n + 1} de {total}")
        p = doc[i]
        if n == 0:
            ajustar_seccion(seccion, p)
        else:
            anterior = doc[elegidas[n - 1]].rect
            if abs(anterior.width - p.rect.width) > 2 or abs(anterior.height - p.rect.height) > 2:
                from docx.enum.section import WD_SECTION
                ajustar_seccion(word.add_section(WD_SECTION.NEW_PAGE), p)
            else:
                word.add_paragraph().add_run().add_break(WD_BREAK.PAGE)
        ancho_util = p.rect.width - 72
        # tablas de la hoja
        tablas = []
        try:
            for tb in p.find_tables().tables:
                datos = tb.extract()
                if datos and len(datos) >= 1 and max(len(f) for f in datos) >= 2:
                    tablas.append((pymupdf.Rect(tb.bbox), datos))
        except Exception:
            tablas = []
        # gráficos dibujados (barras, pasteles, logos de líneas): van como imagen para que se vean igual.
        # Una tabla con rayas también es "dibujo": si la tabla ocupa casi todo el dibujo, es tabla;
        # si es un pedacito dentro del dibujo (ej. las barras de un gráfico), es parte del gráfico.
        graficos = []
        try:
            area_hoja = abs(p.rect)
            for g in p.cluster_drawings():
                g = pymupdf.Rect(g)
                if abs(g) > area_hoja * 0.015 and g.width > 40 and g.height > 30 and abs(g) < area_hoja * 0.8:
                    graficos.append(g)
        except Exception:
            graficos = []
        tablas_ok = []
        for r, d in tablas:
            contenedor = next((g for g in graficos if g.contains(r) or abs(g & r) > abs(r) * 0.9), None)
            if contenedor is None:
                tablas_ok.append((r, d))
            elif abs(r) >= abs(contenedor) * 0.7:
                tablas_ok.append((r, d))
                graficos.remove(contenedor)
        graficos = [g for g in graficos if not any(abs(g & r) > abs(g) * 0.5 for r, _ in tablas_ok)]
        cajas_tablas = [r for r, _ in tablas_ok] + graficos
        piezas = [(r.y0, r.x0, "tabla", d) for r, d in tablas_ok] + [(g.y0, g.x0, "grafico", g) for g in graficos]
        info_hoja = p.get_text("dict", flags=pymupdf.TEXTFLAGS_DICT & ~pymupdf.TEXT_PRESERVE_IMAGES)
        for b in info_hoja["blocks"]:
            if b.get("type") == 0 and not dentro(b["bbox"], cajas_tablas):
                piezas.append((b["bbox"][1], b["bbox"][0], "texto", b))
        try:
            for im in p.get_image_info(xrefs=True):
                if im.get("xref") and not dentro(im["bbox"], cajas_tablas):
                    piezas.append((im["bbox"][1], im["bbox"][0], "imagen", im))
        except Exception:
            pass
        piezas.sort(key=lambda x: (round(x[0] / 3), x[1]))
        izquierda = p.rect.x0 + 36
        for _, _, tipo, dato in piezas:
            if tipo == "texto":
                lineas = [l for l in dato["lines"] if "".join(sp["text"] for sp in l["spans"]).strip()]
                if not lineas:
                    continue
                par = word.add_paragraph()
                par.paragraph_format.space_after = Pt(4)
                bx0, _, bx1, _ = dato["bbox"]
                centro = (bx0 + bx1) / 2
                if len(lineas) <= 2 and abs(centro - p.rect.width / 2) < 20 and bx0 > izquierda + 40:
                    par.alignment = WD_ALIGN_PARAGRAPH.CENTER
                elif len(lineas) <= 2 and bx0 > p.rect.width * 0.55:
                    par.alignment = WD_ALIGN_PARAGRAPH.RIGHT
                else:
                    sangria = max(0, bx0 - izquierda)
                    if sangria > 6:
                        par.paragraph_format.left_indent = Pt(min(sangria, ancho_util * 0.6))
                for k, linea in enumerate(lineas):
                    if k:
                        previo = "".join(sp["text"] for sp in lineas[k - 1]["spans"]).rstrip()
                        ancho_previo = lineas[k - 1]["bbox"][2] - lineas[k - 1]["bbox"][0]
                        if ancho_previo < (bx1 - bx0) * 0.6:
                            par.add_run().add_break()  # renglón corto: era un salto de línea de verdad
                        elif not previo.endswith("-"):
                            par.add_run(" ")
                    for sp in linea["spans"]:
                        texto = sp["text"].rstrip() if sp is linea["spans"][-1] else sp["text"]
                        if not texto:
                            continue
                        run = par.add_run(texto)
                        run.font.size = Pt(max(5, round(sp["size"] * 2) / 2))
                        nombre = sp.get("font", "")
                        run.bold = bool(sp["flags"] & 16) or "bold" in nombre.lower()
                        run.italic = bool(sp["flags"] & 2) or "italic" in nombre.lower()
                        if sp.get("color"):
                            run.font.color.rgb = color_rgb(sp["color"])
                        limpio = nombre.split("+")[-1].split("-")[0].split(",")[0]
                        if limpio:
                            run.font.name = limpio
            elif tipo == "grafico":
                try:
                    pix = p.get_pixmap(clip=dato, dpi=150, alpha=False)
                    word.add_paragraph().add_run().add_picture(io.BytesIO(pix.tobytes("png")),
                                                               width=Pt(max(12, min(dato.width, ancho_util))))
                except Exception:
                    pass
            elif tipo == "tabla":
                filas = len(dato)
                cols = max(len(f) for f in dato)
                tabla = word.add_table(rows=filas, cols=cols)
                tabla.style = "Table Grid"
                for r_i, fila in enumerate(dato):
                    for c_i in range(cols):
                        valor = fila[c_i] if c_i < len(fila) else ""
                        tabla.cell(r_i, c_i).text = "" if valor is None else str(valor)
                word.add_paragraph()
            else:
                try:
                    imagen = doc.extract_image(dato["xref"])
                    bb = pymupdf.Rect(dato["bbox"])
                    ancho_pt = max(12, min(bb.width, ancho_util))
                    datos_img = imagen["image"]
                    if imagen.get("ext") not in ("png", "jpeg", "jpg", "bmp", "gif", "tiff"):
                        pix = pymupdf.Pixmap(doc, dato["xref"])
                        if pix.n - pix.alpha >= 4:
                            pix = pymupdf.Pixmap(pymupdf.csRGB, pix)
                        datos_img = pix.tobytes("png")
                    word.add_paragraph().add_run().add_picture(io.BytesIO(datos_img), width=Pt(ancho_pt))
                except Exception:
                    pass
    doc.close()
    _avisar(progreso, total, total, "Guardando…")
    word.save(salida)
    return salida


def _pdf_a_word_exacto(ruta, salida, clave, paginas, progreso, cancelar):
    """Con el Word instalado. Para que no sea lento ni se quede colgado:
    - se le pasa solo las hojas elegidas,
    - se apaga el aviso oculto "Word convertirá el PDF…" (que deja Word esperando sin que se vea),
    - si el usuario cancela, se cierra ESE Word (no los que el usuario tenga abiertos)."""
    temporal = os.path.join(tempfile.gettempdir(), f"motorpdf_word_{os.getpid()}_{int(time.time())}.pdf")
    _d = abrir(ruta, clave)
    total_hojas = _d.page_count
    _d.close()
    _avisar(progreso, 0, 0, "Preparando el PDF para Word…")
    # copia sin contraseña y solo con las hojas elegidas
    desproteger(ruta, temporal, clave) if (clave or info(ruta).get("restringido")) else shutil.copyfile(ruta, temporal)
    if paginas is not None and len(paginas) < total_hojas:
        pdf = abrir_rapido(temporal, unificar=False)
        try:
            guardar_paginas(pdf, list(paginas), temporal + ".sel.pdf")
        finally:
            pdf.close()
        os.replace(temporal + ".sel.pdf", temporal)
    n_hojas = len(paginas) if paginas is not None else total_hojas
    try:
        _revisar_cancelar(cancelar)
        return _word_com(temporal, salida, n_hojas, progreso, cancelar)
    finally:
        try:
            os.remove(temporal)
        except OSError:
            pass


def _pids_word():
    try:
        sal = subprocess.run(["tasklist", "/FI", "IMAGENAME eq WINWORD.EXE", "/FO", "CSV", "/NH"],
                             capture_output=True, text=True, timeout=15,
                             creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0)).stdout
        return {int(l.split('","')[1]) for l in sal.splitlines() if l.startswith('"WINWORD')}
    except Exception:
        return set()


def _apagar_aviso_pdf_word():
    """Word muestra 'Word convertirá su PDF en un documento editable…' y espera un clic.
    Con Word oculto ese aviso no se ve y parece que se tarda para siempre."""
    try:
        import winreg
        for version in ("16.0", "15.0"):
            try:
                k = winreg.CreateKey(winreg.HKEY_CURRENT_USER, rf"Software\Microsoft\Office\{version}\Word\Options")
                winreg.SetValueEx(k, "DisableConvertPdfWarning", 0, winreg.REG_DWORD, 1)
                winreg.CloseKey(k)
            except OSError:
                pass
    except Exception:
        pass


def _word_com(ruta, salida, n_hojas, progreso, cancelar):
    import pythoncom
    import win32com.client
    _apagar_aviso_pdf_word()
    pythoncom.CoInitialize()
    antes = _pids_word()
    app = None
    nuevos = set()
    terminado = threading.Event()

    def vigilar():
        # avance aproximado (Word no informa) y cancelar = cerrar ese Word
        inicio = time.time()
        estimado = 8 + 1.2 * max(1, n_hojas)
        while not terminado.wait(0.5):
            pasado = time.time() - inicio
            _avisar(progreso, min(95, int(pasado * 100 / estimado)), 100,
                    f"Word está convirtiendo {n_hojas} hojas… ({int(pasado)} s)")
            if cancelar is not None and cancelar.is_set():
                for pid in nuevos:
                    subprocess.run(["taskkill", "/PID", str(pid), "/F"], capture_output=True,
                                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
                return

    hilo = threading.Thread(target=vigilar, daemon=True)
    try:
        try:
            app = win32com.client.DispatchEx("Word.Application")
        except Exception:
            raise RuntimeError("No se encontró Microsoft Word en esta computadora.")
        nuevos.update(_pids_word() - antes)
        hilo.start()
        app.Visible = False
        app.DisplayAlerts = 0
        for opcion, valor in (("ConfirmConversions", False), ("UpdateLinksAtOpen", False)):
            try:
                setattr(app.Options, opcion, valor)
            except Exception:
                pass
        try:
            app.AutomationSecurity = 3  # sin macros
        except Exception:
            pass
        try:
            d = app.Documents.Open(os.path.abspath(ruta), False, True, False)  # (archivo, ConfirmConversions, ReadOnly, AddToRecentFiles)
            _revisar_cancelar(cancelar)
            d.SaveAs2(os.path.abspath(salida), 16)  # 16 = .docx
            d.Close(False)
        except Cancelado:
            raise
        except Exception:
            if cancelar is not None and cancelar.is_set():
                raise Cancelado()
            raise
        _avisar(progreso, 100, 100, "Listo")
        return salida
    finally:
        terminado.set()
        if app is not None:
            try:
                app.Quit()
            except Exception:
                pass
        pythoncom.CoUninitialize()


def pdf_a_excel(ruta, salida, clave=None):
    """Pasa las tablas de cada hoja a Excel (una pestaña por hoja).
    Si una hoja no tiene tabla, pasa sus líneas de texto."""
    import pdfplumber
    from openpyxl import Workbook
    from openpyxl.styles import Font
    libro = Workbook()
    libro.remove(libro.active)
    with pdfplumber.open(ruta, password=clave or "") as pdf:
        for n, pag in enumerate(pdf.pages, 1):
            _paso(n - 1, len(pdf.pages), f"Hoja {n} de {len(pdf.pages)}")
            hoja = libro.create_sheet(f"Hoja {n}")
            tablas = pag.extract_tables() or []
            fila = 1
            if tablas:
                for t in tablas:
                    for r in t:
                        for c, v in enumerate(r, 1):
                            hoja.cell(row=fila, column=c, value=_valor_celda(v))
                        fila += 1
                    fila += 1
            else:
                for linea in (pag.extract_text() or "").splitlines():
                    columnas = re.split(r"\s{2,}", linea.strip())
                    for c, v in enumerate(columnas, 1):
                        hoja.cell(row=fila, column=c, value=_valor_celda(v))
                    fila += 1
            for celda in hoja[1]:
                celda.font = Font(bold=True)
            for col in hoja.columns:
                largo = max((len(str(c.value)) for c in col if c.value is not None), default=8)
                hoja.column_dimensions[col[0].column_letter].width = min(60, max(9, largo + 2))
    if not libro.sheetnames:
        libro.create_sheet("Hoja 1")
    os.makedirs(os.path.dirname(os.path.abspath(salida)), exist_ok=True)
    libro.save(salida)
    return salida


def _valor_celda(v):
    """Convierte '1,234.56' o 'L 1,234.56' en número si se puede; si no, deja el texto."""
    if v is None:
        return None
    s = str(v).strip()
    limpio = re.sub(r"^(L\.?|\$|USD)\s*", "", s).replace(",", "")
    if re.fullmatch(r"-?\d+(\.\d+)?", limpio):
        try:
            return float(limpio) if "." in limpio else int(limpio)
        except ValueError:
            pass
    return s


EXT_WORD = (".doc", ".docx", ".rtf", ".odt")
EXT_EXCEL = (".xls", ".xlsx", ".xlsm", ".ods", ".csv")
EXT_OFFICE = EXT_WORD + EXT_EXCEL + (".ppt", ".pptx")


def office_a_pdf(ruta, salida):
    """Usa el Word / Excel / PowerPoint instalado en la computadora para convertir a PDF."""
    if os.name != "nt":
        raise RuntimeError("Esta conversión necesita Microsoft Office en Windows.")
    import pythoncom
    import win32com.client
    ruta = os.path.abspath(ruta)
    salida = os.path.abspath(salida)
    os.makedirs(os.path.dirname(salida), exist_ok=True)
    ext = os.path.splitext(ruta)[1].lower()
    pythoncom.CoInitialize()
    try:
        if ext in EXT_WORD:
            app = win32com.client.DispatchEx("Word.Application")
            app.Visible = False
            app.DisplayAlerts = 0
            try:
                d = app.Documents.Open(ruta, ReadOnly=True, AddToRecentFiles=False)
                d.ExportAsFixedFormat(salida, 17)  # 17 = PDF
                d.Close(False)
            finally:
                app.Quit()
        elif ext in EXT_EXCEL:
            app = win32com.client.DispatchEx("Excel.Application")
            app.Visible = False
            app.DisplayAlerts = False
            try:
                libro = app.Workbooks.Open(ruta, ReadOnly=True)
                libro.ExportAsFixedFormat(0, salida)  # 0 = PDF
                libro.Close(False)
            finally:
                app.Quit()
        elif ext in (".ppt", ".pptx"):
            app = win32com.client.DispatchEx("PowerPoint.Application")
            try:
                pres = app.Presentations.Open(ruta, ReadOnly=True, WithWindow=False)
                pres.SaveAs(salida, 32)  # 32 = PDF
                pres.Close()
            finally:
                app.Quit()
        else:
            raise RuntimeError("Tipo de archivo no soportado para convertir a PDF.")
    except Exception as e:
        if "Invalid class string" in str(e) or "-2147221005" in str(e):
            raise RuntimeError("No se encontró Microsoft Office en esta computadora.")
        raise
    finally:
        pythoncom.CoUninitialize()
    return salida


# --------------------------------------------------------------- dibujar
def renderizar(doc_o_ruta, indice, ancho_px=200, rot_extra=0, clave=None):
    """Devuelve una imagen PNG (bytes) de una hoja, del ancho pedido."""
    cerrar = False
    if isinstance(doc_o_ruta, str):
        doc = abrir(doc_o_ruta, clave)
        cerrar = True
    else:
        doc = doc_o_ruta
    p = doc[indice]
    ancho_visible = p.rect.width if rot_extra % 180 == 0 else p.rect.height
    zoom = max(0.05, ancho_px / max(1, ancho_visible))
    mat = pymupdf.Matrix(zoom, zoom).prerotate(rot_extra)
    pix = p.get_pixmap(matrix=mat, alpha=False)
    datos = pix.tobytes("png")
    if cerrar:
        doc.close()
    return datos
