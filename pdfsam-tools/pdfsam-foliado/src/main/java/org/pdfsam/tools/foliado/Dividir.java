/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import org.sejda.impl.sambox.component.PagesExtractor;
import org.sejda.impl.sambox.component.optimization.NameResourcesDuplicator;
import org.sejda.impl.sambox.component.optimization.ResourceDictionaryCleaner;
import org.sejda.impl.sambox.component.optimization.ResourcesHitter;
import org.sejda.model.encryption.NoEncryptionAtRest;
import org.sejda.model.exception.TaskException;
import org.sejda.model.output.CompressionPolicy;
import org.sejda.sambox.cos.COSArray;
import org.sejda.sambox.cos.COSBase;
import org.sejda.sambox.cos.COSDictionary;
import org.sejda.sambox.cos.COSName;
import org.sejda.sambox.cos.COSStream;
import org.sejda.sambox.output.ExistingPagesSizePredictor;
import org.sejda.sambox.output.WriteOption;
import org.sejda.sambox.pdmodel.PDDocument;
import org.sejda.sambox.pdmodel.PDPage;
import org.sejda.sambox.pdmodel.PDResources;
import org.sejda.sambox.pdmodel.common.PDStream;
import org.sejda.sambox.pdmodel.graphics.color.PDColorSpace;
import org.sejda.sambox.pdmodel.graphics.image.PDImageXObject;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Dividir un PDF por peso máximo (MB), traído de otro programa del usuario.
 * <p>
 * Cómo trabaja:
 * <ol>
 * <li><b>Plan</b>: va agregando hojas a la parte y calcula cuánto pesaría (con el mismo medidor que usa el
 * "Dividir por tamaño" de fábrica de PDFsam: cada imagen o letra que comparten varias hojas se cuenta UNA sola
 * vez, y las cosas que la hoja no usa no se cuentan). Cuando la hoja siguiente ya no cabe, se empieza otra parte.
 * Una hoja que sola pesa más que el límite queda sola en su parte.</li>
 * <li><b>Guardar</b>: cada parte se guarda con el mismo copiador que usa PDFsam (conserva marcadores, enlaces y
 * formularios de esas hojas) y después se revisa su peso <b>real</b> en el disco: si se
 * pasara del límite, se le quitan las últimas hojas y se pasan a la parte siguiente.</li>
 * <li><b>ZIP</b>: todas las partes van dentro de un solo ZIP ("balanza partes.zip"). Los PDF ya vienen
 * comprimidos, así que se guardan tal cual (rápido).</li>
 * </ol>
 * Opcional: comprimir antes (achica y pasa a JPG las imágenes grandes, cada una UNA sola vez).
 */
final class Dividir {
    static final long MB = 1024L * 1024L;

    // mismas cuentas que el medidor de PDFsam: cabecera + ID del archivo + un poquito por cada hoja
    private static final int CABECERA = 15 + 70;
    private static final int POR_HOJA = 10;

    private Dividir() {
    }

    /** Se canceló a propósito (botón Cancelar): no es un error. */
    static final class Cancelado extends IOException {
        Cancelado() {
            super("Se canceló. No se guardó nada.");
        }
    }

    /** Nivel de compresión: a partir de cuántos puntos por pulgada se achica, a cuántos queda y la calidad JPG. */
    enum Nivel {
        BAJA("Baja", 200, 150, 0.85f), MEDIA("Media", 150, 120, 0.70f), ALTA("Alta", 110, 90, 0.50f);

        final String texto;
        /** lado largo máximo de la imagen en píxeles (pensando en una hoja carta u oficio completa) */
        final int ladoUmbral, ladoObjetivo;
        final float calidad;

        Nivel(String texto, int umbralDpi, int objetivoDpi, float calidad) {
            this.texto = texto;
            this.ladoUmbral = umbralDpi * 11;
            this.ladoObjetivo = objetivoDpi * 11;
            this.calidad = calidad;
        }

        static Nivel de(String nombre) {
            for (Nivel n : values()) {
                if (n.name().equalsIgnoreCase(nombre)) {
                    return n;
                }
            }
            return MEDIA;
        }
    }

    /**
     * Cómo van a quedar las partes: las hojas de cada una (índices desde 0), lo que se calcula que pesa cada una y
     * las hojas que solas ya pesan más que el límite.
     */
    record Plan(List<List<Integer>> partes, List<Long> pesos, Set<Integer> pesadas, long limite, int hojas) {
        int cantidad() {
            return partes.size();
        }

        /** ¿En qué parte va la hoja i? (-1 si en ninguna) */
        int parteDe(int hoja) {
            for (int k = 0; k < partes.size(); k++) {
                List<Integer> p = partes.get(k);
                if (!p.isEmpty() && hoja >= p.get(0) && hoja <= p.get(p.size() - 1)) {
                    return k;
                }
            }
            return -1;
        }
    }

    /** Una parte ya guardada. */
    record Parte(File archivo, int desde, int hasta, long peso) {
        int hojas() {
            return hasta - desde + 1;
        }
    }

    // ------------------------------------------------------------------ nombres
    /** Quita lo que Windows no acepta en un nombre de archivo. */
    static String limpiarNombre(String texto) {
        String t = String.valueOf(texto == null ? "" : texto).replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]+", "_");
        t = t.replaceAll("^[ .]+|[ .]+$", "");
        if (t.length() > 120) {
            t = t.substring(0, 120).replaceAll("[ .]+$", "");
        }
        return t.isEmpty() ? "archivo" : t;
    }

    /** La palabra en el mismo estilo que el nombre: HOLA -> PARTE, hola -> parte, Hola o mezcla -> Parte. */
    static String palabraComo(String base, String palabra) {
        boolean hayLetras = false, todasMayus = true, todasMinus = true;
        for (int i = 0; i < base.length(); ) {
            int c = base.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isLetter(c)) {
                hayLetras = true;
                todasMayus &= Character.isUpperCase(c);
                todasMinus &= Character.isLowerCase(c);
            }
        }
        if (hayLetras && todasMayus) {
            return palabra.toUpperCase(Locale.ROOT);
        }
        if (hayLetras && todasMinus) {
            return palabra.toLowerCase(Locale.ROOT);
        }
        return palabra.isEmpty() ? palabra :
                palabra.substring(0, 1).toUpperCase(Locale.ROOT) + palabra.substring(1).toLowerCase(Locale.ROOT);
    }

    /** "balanza" + 2 -> "balanza parte 2" (sin .pdf). */
    static String nombreParte(String base, int numero) {
        return base + " " + palabraComo(base, "parte") + " " + numero;
    }

    /** "balanza" -> "balanza partes.zip"; "BALANZA" -> "BALANZA PARTES.zip". */
    static String nombreZip(String base) {
        return base + " " + palabraComo(base, "partes") + ".zip";
    }

    /** 1536000 -> "1,5 MB" (con coma decimal). */
    static String textoPeso(long bytes) {
        String[] unidades = { "GB", "MB", "KB" };
        long[] tamanos = { 1024L * 1024 * 1024, MB, 1024 };
        for (int i = 0; i < unidades.length; i++) {
            if (bytes >= tamanos[i]) {
                return String.format(Locale.ROOT, "%.1f %s", bytes / (double) tamanos[i], unidades[i]).replace('.', ',');
            }
        }
        return bytes + " B";
    }

    /** 21787 -> "21.787" (con punto de miles, como se escribe en Honduras). */
    static String miles(long n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', '.');
    }

    /** "10", "9,5" o "9.5" -> bytes. null si no es un número mayor que cero. */
    static Long limite(String texto) {
        if (texto == null) {
            return null;
        }
        try {
            double v = Double.parseDouble(texto.trim().replace(',', '.'));
            if (v <= 0 || Double.isNaN(v) || Double.isInfinite(v)) {
                return null;
            }
            return (long) (v * MB);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void revisar(Ui.Progreso p) throws Cancelado {
        if (p != null && p.cancelado()) {
            throw new Cancelado();
        }
    }

    private static void avisar(Ui.Progreso p, double fraccion, String texto) {
        if (p != null) {
            p.poner(fraccion, texto);
        }
    }

    // ------------------------------------------------------------------ plan
    /**
     * Arma el plan: partes de hojas seguidas, lo más llenas posible sin pasar 'limite' (bytes).
     *
     * @param desde y hasta: fracción de la barra de avance que le toca a este paso
     */
    static Plan planear(PDDocument doc, long limite, Ui.Progreso p, double desde, double hasta) throws IOException {
        int total = doc.getNumberOfPages();
        List<List<Integer>> partes = new ArrayList<>();
        List<Long> pesos = new ArrayList<>();
        Set<Integer> pesadas = new TreeSet<>();
        List<Integer> actual = new ArrayList<>();
        long pesoActual = 0;
        ExistingPagesSizePredictor medidor = null;
        try {
            for (int i = 0; i < total; i++) {
                revisar(p);
                if (i % 5 == 0) {
                    avisar(p, desde + (hasta - desde) * i / Math.max(1, total),
                            "Calculando las partes · hoja " + miles(i + 1) + " de " + miles(total));
                }
                if (medidor == null) {
                    avisar(p, desde, "Preparando el cálculo de pesos de las " + miles(total) + " hojas…");
                    medidor = medidorNuevo(doc);
                }
                medidor.addPage(copiaParaMedir(doc.getPage(i)));
                long peso = pesoMedido(medidor);
                if (!actual.isEmpty() && peso > limite) {
                    // esta hoja ya no cabe: la parte se cierra sin ella y la hoja empieza la siguiente
                    partes.add(actual);
                    pesos.add(pesoActual);
                    actual = new ArrayList<>();
                    cerrar(medidor);
                    medidor = medidorNuevo(doc);
                    medidor.addPage(copiaParaMedir(doc.getPage(i)));
                    peso = pesoMedido(medidor);
                }
                actual.add(i);
                pesoActual = peso;
                if (actual.size() == 1 && peso > limite) {
                    pesadas.add(i);
                }
            }
            if (!actual.isEmpty()) {
                partes.add(actual);
                pesos.add(pesoActual);
            }
        } finally {
            cerrar(medidor);
        }
        avisar(p, hasta, null);
        return new Plan(partes, pesos, pesadas, limite, total);
    }

    private static ExistingPagesSizePredictor medidorNuevo(PDDocument doc) throws IOException {
        ExistingPagesSizePredictor m = ExistingPagesSizePredictor.instance(WriteOption.COMPRESS_STREAMS,
                WriteOption.XREF_STREAM);
        m.addIndirectReferenceFor(doc.getDocumentInformation());
        m.addIndirectReferenceFor(doc.getDocumentCatalog().getViewerPreferences());
        return m;
    }

    private static long pesoMedido(ExistingPagesSizePredictor m) throws IOException {
        long cuerpo = m.predictedPagesSize();
        // startxref + %%EOF + saltos de línea
        long pie = 17 + Long.toString(cuerpo).length();
        return CABECERA + cuerpo + m.predictedXrefTableSize() + pie + m.pages() * POR_HOJA;
    }

    private static void cerrar(ExistingPagesSizePredictor m) {
        if (m != null) {
            try {
                m.close();
            } catch (IOException | RuntimeException e) {
                // nada
            }
        }
    }

    /**
     * Copia de la hoja solo para medir (igual que hace PDFsam): sin lo que podría arrastrar al resto del PDF
     * (enlaces a otras hojas, la hoja "dueña" de las notas...) y sin los recursos que la hoja no usa.
     */
    private static PDPage copiaParaMedir(PDPage hoja) {
        PDPage copia = new PDPage(hoja.getCOSObject().duplicate());
        copia.setCropBox(hoja.getCropBox());
        copia.setMediaBox(hoja.getMediaBox());
        copia.setResources(hoja.getResources());
        copia.setRotation(hoja.getRotation());
        copia.getCOSObject().removeItem(COSName.B);
        COSArray notas = hoja.getCOSObject().getDictionaryObject(COSName.ANNOTS, COSArray.class);
        if (notas != null) {
            COSArray limpias = new COSArray();
            for (int i = 0; i < notas.size(); i++) {
                COSBase b = notas.getObject(i);
                if (b instanceof COSDictionary d) {
                    COSDictionary a = d.duplicate();
                    a.removeItem(COSName.P);
                    a.removeItem(COSName.DEST);
                    a.removeItem(COSName.POPUP);
                    a.removeItem(COSName.PARENT);
                    COSDictionary accion = a.getDictionaryObject(COSName.A, COSDictionary.class);
                    if (accion != null && accion.containsKey(COSName.D)) {
                        a.removeItem(COSName.A);
                    }
                    limpias.add(a);
                }
            }
            copia.getCOSObject().setItem(COSName.ANNOTS, limpias);
        }
        try {
            new NameResourcesDuplicator().andThen(new ResourcesHitter()).accept(copia);
            new ResourceDictionaryCleaner().clean(copia);
        } catch (RuntimeException e) {
            // contenido raro: se mide sin limpiar (queda un poco más pesado en el cálculo, nunca más liviano)
        }
        COSBase contenido = hoja.getCOSObject().getDictionaryObject(COSName.CONTENTS);
        if (contenido instanceof COSStream s) {
            copia.getCOSObject().setItem(COSName.CONTENTS, new StreamParaMedir(s));
        } else if (contenido instanceof COSArray arr) {
            COSArray copiaArr = new COSArray();
            for (int i = 0; i < arr.size(); i++) {
                if (arr.getObject(i) instanceof COSStream s) {
                    copiaArr.add(new StreamParaMedir(s));
                }
            }
            copia.getCOSObject().setItem(COSName.CONTENTS, copiaArr);
        }
        copia.sanitizeDictionary();
        return copia;
    }

    /** El contenido de la hoja, solo con su peso (para medir sin tocar el original). */
    private static final class StreamParaMedir extends COSStream {
        private long largo;

        StreamParaMedir(COSStream original) {
            super(original.duplicate());
            try {
                largo = original.getFilteredLength();
            } catch (IOException e) {
                largo = 0;
            }
        }

        @Override
        public long getFilteredLength() throws IOException {
            return largo;
        }
    }

    // ------------------------------------------------------------------ guardar
    /**
     * Guarda cada parte en 'carpeta' ("balanza parte 1.pdf", "balanza parte 2.pdf"...). Al guardar cada una revisa
     * su peso real: si se pasa del límite, le quita las últimas hojas y las pasa a la parte siguiente.
     */
    static List<Parte> guardarPartes(PDDocument doc, Plan plan, File carpeta, String base, Ui.Progreso p,
            double desde, double hasta) throws IOException {
        Deque<List<Integer>> pendientes = new ArrayDeque<>();
        for (List<Integer> parte : plan.partes()) {
            pendientes.add(new ArrayList<>(parte));
        }
        long limite = plan.limite();
        int total = Math.max(1, plan.hojas());
        int hechas = 0, n = 0;
        List<Parte> listas = new ArrayList<>();
        while (!pendientes.isEmpty()) {
            revisar(p);
            List<Integer> parte = pendientes.pollFirst();
            if (parte.isEmpty()) {
                continue;
            }
            n++;
            File salida = new File(carpeta, nombreParte(base, n) + ".pdf");
            avisar(p, desde + (hasta - desde) * hechas / total, "Guardando las partes · parte " + n + " · hoja "
                    + miles(hechas + 1) + " a " + miles(hechas + parte.size()) + " de " + miles(plan.hojas()));
            guardarHojas(doc, parte, salida);
            long real = salida.length();
            while (parte.size() > 1 && real > limite) {
                revisar(p);
                // se pasó: se quitan de un solo las hojas que sobran (proporcional), no de una en una
                int quitar = (int) Math.max(1, Math.min(parte.size() - 1,
                        (long) (parte.size() * (1 - (double) limite / real) * 1.15) + 1));
                List<Integer> sobran = new ArrayList<>(parte.subList(parte.size() - quitar, parte.size()));
                parte = new ArrayList<>(parte.subList(0, parte.size() - quitar));
                List<Integer> siguiente = pendientes.peekFirst();
                if (siguiente != null && !siguiente.isEmpty()
                        && siguiente.get(0) == sobran.get(sobran.size() - 1) + 1) {
                    siguiente.addAll(0, sobran);
                } else {
                    pendientes.addFirst(sobran);
                }
                avisar(p, desde + (hasta - desde) * hechas / total, "Ajustando la parte " + n + " · se pasaba "
                        + "del límite: " + quitar + (quitar == 1 ? " hoja pasa" : " hojas pasan") + " a la siguiente");
                guardarHojas(doc, parte, salida);
                real = salida.length();
            }
            hechas += parte.size();
            listas.add(new Parte(salida, parte.get(0), parte.get(parte.size() - 1), real));
        }
        avisar(p, hasta, null);
        return listas;
    }

    /** Guarda solo esas hojas (índices desde 0) en un PDF nuevo. */
    static void guardarHojas(PDDocument doc, List<Integer> hojas, File salida) throws IOException {
        try {
            guardarHojas(doc, hojas, salida, true);
        } catch (IOException | RuntimeException e) {
            if (e instanceof Cancelado) {
                throw e;
            }
            // si limpiar lo que no se usa falla (contenido raro), se guarda sin limpiar: pesa un poco más, pero sale
            guardarHojas(doc, hojas, salida, false);
        }
    }

    private static void guardarHojas(PDDocument doc, List<Integer> hojas, File salida, boolean limpiar)
            throws IOException {
        File carpeta = salida.getAbsoluteFile().getParentFile();
        Files.createDirectories(carpeta.toPath());
        File tmp = File.createTempFile("pdfsam_parte_", ".pdf.tmp", carpeta);
        PagesExtractor copiador = new PagesExtractor(doc);
        try {
            for (int h : hojas) {
                copiador.retain(h + 1, null);
            }
            copiador.setCompressionPolicy(CompressionPolicy.COMPRESS);
            if (limpiar) {
                copiador.optimize();
            }
            copiador.save(tmp, false, NoEncryptionAtRest.INSTANCE);
            Files.move(tmp.toPath(), salida.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (TaskException e) {
            throw new IOException("No se pudo guardar " + salida.getName() + ": " + e.getMessage(), e);
        } finally {
            copiador.close();
            Files.deleteIfExists(tmp.toPath());
        }
    }

    // ------------------------------------------------------------------ ZIP
    /**
     * Pone los archivos en un ZIP (sin carpetas adentro). Los PDF ya vienen comprimidos: se guardan tal cual, sin
     * volver a comprimir (rápido aunque pesen mucho). Se arma aparte y al final se pone en su lugar: nunca queda un
     * ZIP a medias.
     */
    static void empaquetarZip(List<File> archivos, File zip, Ui.Progreso p, double desde, double hasta)
            throws IOException {
        File carpeta = zip.getAbsoluteFile().getParentFile();
        Files.createDirectories(carpeta.toPath());
        Path tmp = File.createTempFile("pdfsam_zip_", ".zip.tmp", carpeta).toPath();
        try {
            try (OutputStream o = Files.newOutputStream(tmp); ZipOutputStream z = new ZipOutputStream(o)) {
                for (int k = 0; k < archivos.size(); k++) {
                    revisar(p);
                    File a = archivos.get(k);
                    avisar(p, desde + (hasta - desde) * k / Math.max(1, archivos.size()),
                            "Armando el ZIP · parte " + (k + 1) + " de " + archivos.size());
                    ZipEntry e = new ZipEntry(a.getName());
                    String n = a.getName().toLowerCase(Locale.ROOT);
                    if (n.endsWith(".pdf") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")
                            || n.endsWith(".zip")) {
                        e.setMethod(ZipEntry.STORED);
                        e.setSize(a.length());
                        e.setCompressedSize(a.length());
                        e.setCrc(crc(a));
                    }
                    z.putNextEntry(e);
                    Files.copy(a.toPath(), z);
                    z.closeEntry();
                }
            }
            Files.move(tmp, zip.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
        avisar(p, hasta, null);
    }

    private static long crc(File f) throws IOException {
        CRC32 c = new CRC32();
        byte[] buf = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(f.toPath())) {
            int r;
            while ((r = in.read(buf)) > 0) {
                c.update(buf, 0, r);
            }
        }
        return c.getValue();
    }

    // ------------------------------------------------------------------ comprimir
    /**
     * Baja el peso del PDF antes de dividir: achica y pasa a JPG cada imagen grande UNA sola vez (aunque se use en
     * cientos de hojas). No toca el texto ni las letras. Devuelve false si así no pesa menos (entonces conviene
     * dividir el original y 'salida' no se usa).
     */
    static boolean comprimir(File entrada, String clave, Nivel nivel, File salida, Ui.Progreso p, double desde,
            double hasta) throws IOException {
        avisar(p, desde, "Abriendo el PDF para comprimirlo…");
        try (PDDocument doc = Motor.abrir(entrada, clave)) {
            Set<COSStream> mascaras = Collections.newSetFromMap(new IdentityHashMap<>());
            List<COSStream> imagenes = imagenesDe(doc, mascaras, p, desde, desde + (hasta - desde) * 0.15);
            int total = imagenes.size();
            double d2 = desde + (hasta - desde) * 0.15;
            if (total == 0) {
                avisar(p, hasta, null);
                return false; // no tiene fotos ni imágenes: no hay nada que comprimir
            }
            int cambiadas = 0;
            for (int k = 0; k < total; k++) {
                revisar(p);
                if (k % 2 == 0) {
                    avisar(p, d2 + (hasta - d2) * 0.8 * k / Math.max(1, total),
                            "Comprimiendo imágenes · imagen " + miles(k + 1) + " de " + miles(total));
                }
                try {
                    if (comprimirImagen(imagenes.get(k), mascaras, nivel)) {
                        cambiadas++;
                    }
                } catch (IOException | RuntimeException e) {
                    // si una imagen no se puede leer, se deja como estaba
                }
            }
            revisar(p);
            if (cambiadas == 0) {
                avisar(p, hasta, null);
                return false; // sus imágenes ya estaban livianas: guardarlo de nuevo solo gastaría tiempo
            }
            avisar(p, d2 + (hasta - d2) * 0.85, "Guardando el PDF comprimido · puede tardar un poco");
            Motor.guardar(doc, salida);
        }
        avisar(p, hasta, null);
        return salida.length() < entrada.length();
    }

    /** Las imágenes que usan las hojas (cada una una sola vez), entrando también en los "formularios" internos. */
    static List<COSStream> imagenesDe(PDDocument doc, Set<COSStream> mascaras) {
        try {
            return imagenesDe(doc, mascaras, null, 0, 0);
        } catch (Cancelado e) {
            return new ArrayList<>();
        }
    }

    /** Igual, avisando el avance hoja por hoja (con PDF de miles de hojas tarda) y dejando cancelar. */
    static List<COSStream> imagenesDe(PDDocument doc, Set<COSStream> mascaras, Ui.Progreso p, double desde,
            double hasta) throws Cancelado {
        Set<COSBase> vistos = Collections.newSetFromMap(new IdentityHashMap<>());
        List<COSStream> imagenes = new ArrayList<>();
        Deque<COSDictionary> recursos = new ArrayDeque<>();
        int totalHojas = doc.getNumberOfPages(), n = 0;
        for (PDPage hoja : doc.getPages()) {
            if (n % 20 == 0) {
                revisar(p);
                avisar(p, desde + (hasta - desde) * n / Math.max(1, totalHojas), "Buscando las imágenes · hoja "
                        + miles(n + 1) + " de " + miles(totalHojas));
            }
            n++;
            PDResources r = hoja.getResources();
            if (r != null && r.getCOSObject() != null && vistos.add(r.getCOSObject())) {
                recursos.add(r.getCOSObject());
            }
        }
        while (!recursos.isEmpty()) {
            COSDictionary res = recursos.pollFirst();
            COSDictionary xobjetos = res.getDictionaryObject(COSName.XOBJECT, COSDictionary.class);
            if (xobjetos == null) {
                continue;
            }
            for (COSName nombre : new ArrayList<>(xobjetos.keySet())) {
                COSBase v = xobjetos.getDictionaryObject(nombre);
                if (!(v instanceof COSStream s) || !vistos.add(s)) {
                    continue;
                }
                COSName tipo = s.getCOSName(COSName.SUBTYPE);
                if (COSName.IMAGE.equals(tipo)) {
                    imagenes.add(s);
                    for (COSName m : List.of(COSName.SMASK, COSName.MASK)) {
                        if (s.getDictionaryObject(m) instanceof COSStream mascara) {
                            mascaras.add(mascara);
                        }
                    }
                } else if (COSName.FORM.equals(tipo)) {
                    COSDictionary sub = s.getDictionaryObject(COSName.RESOURCES, COSDictionary.class);
                    if (sub != null && vistos.add(sub)) {
                        recursos.add(sub);
                    }
                }
            }
        }
        return imagenes;
    }

    private static List<COSName> filtros(COSStream s) {
        List<COSName> r = new ArrayList<>();
        COSBase f = s.getDictionaryObject(COSName.FILTER);
        if (f instanceof COSName n) {
            r.add(n);
        } else if (f instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                if (a.getObject(i) instanceof COSName n) {
                    r.add(n);
                }
            }
        }
        return r;
    }

    /** Achica y pasa a JPG una imagen del PDF si así pesa menos. Devuelve true si la cambió. */
    static boolean comprimirImagen(COSStream s, Set<COSStream> mascaras, Nivel nivel) throws IOException {
        if (mascaras.contains(s) || s.getBoolean(COSName.IMAGE_MASK, false)
                || s.getInt(COSName.BITS_PER_COMPONENT, 8) < 8) {
            return false;
        }
        // máscara de colores (un color que se vuelve transparente): al pasar a JPG cambiarían los colores exactos
        if (s.getDictionaryObject(COSName.MASK) instanceof COSArray) {
            return false;
        }
        List<COSName> f = filtros(s);
        if (f.contains(COSName.JPX_DECODE) || f.contains(COSName.JBIG2_DECODE) || f.contains(COSName.CCITTFAX_DECODE)) {
            return false;
        }
        long original = s.getFilteredLength();
        if (original < 20000) {
            return false; // imágenes chiquitas: no vale la pena
        }
        int ancho = s.getInt(COSName.WIDTH, 0), alto = s.getInt(COSName.HEIGHT, 0);
        if (f.contains(COSName.DCT_DECODE) && Math.max(ancho, alto) <= nivel.ladoUmbral
                && original <= (long) ancho * alto / 8) {
            return false; // ya es un JPG liviano y del tamaño justo: volver a comprimirlo casi no gana nada
        }
        if (s.getDictionaryObject(COSName.SMASK) instanceof COSStream sm && sm.containsKey(COSName.MATTE)) {
            return false; // transparencia especial: se deja tal cual para no cambiar los bordes
        }
        PDImageXObject img = new PDImageXObject(new PDStream(s), null);
        boolean gris;
        try {
            PDColorSpace cs = img.getColorSpace();
            gris = cs != null && cs.getNumberOfComponents() == 1;
        } catch (IOException | RuntimeException e) {
            gris = false;
        }
        BufferedImage leida = img.getImageWithoutMasks();
        if (leida == null) {
            return false;
        }
        int w = leida.getWidth(), h = leida.getHeight();
        int largo = Math.max(w, h);
        if (largo > nivel.ladoUmbral) {
            double escala = nivel.ladoObjetivo / (double) largo;
            w = Math.max(1, (int) Math.round(w * escala));
            h = Math.max(1, (int) Math.round(h * escala));
        }
        BufferedImage lista = achicar(leida, w, h, gris);
        byte[] datos = jpg(lista, nivel.calidad);
        if (datos.length >= original * 0.9) {
            return false; // no gana nada: se deja como estaba
        }
        try (OutputStream o = s.createFilteredStream()) {
            o.write(datos);
        }
        s.setItem(COSName.FILTER, COSName.DCT_DECODE);
        s.removeItem(COSName.DECODE_PARMS);
        s.removeItem(COSName.DECODE);
        s.setInt(COSName.WIDTH, w);
        s.setInt(COSName.HEIGHT, h);
        s.setInt(COSName.BITS_PER_COMPONENT, 8);
        s.setItem(COSName.COLORSPACE, gris ? COSName.DEVICEGRAY : COSName.DEVICERGB);
        return true;
    }

    /** La imagen al tamaño pedido, en gris o en color, sin transparencia (fondo blanco). */
    private static BufferedImage achicar(BufferedImage origen, int w, int h, boolean gris) {
        BufferedImage actual = origen;
        int cw = origen.getWidth(), ch = origen.getHeight();
        // de a mitades primero (si se achica mucho de un solo golpe, se ve granulado)
        while (cw / 2 >= w && ch / 2 >= h) {
            cw /= 2;
            ch /= 2;
            actual = dibujar(actual, cw, ch, BufferedImage.TYPE_INT_RGB);
        }
        return dibujar(actual, w, h, gris ? BufferedImage.TYPE_BYTE_GRAY : BufferedImage.TYPE_INT_RGB);
    }

    private static BufferedImage dibujar(BufferedImage origen, int w, int h, int tipo) {
        BufferedImage b = new BufferedImage(w, h, tipo);
        Graphics2D g = b.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(origen, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return b;
    }

    private static byte[] jpg(BufferedImage img, float calidad) throws IOException {
        Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName("jpeg");
        if (!it.hasNext()) {
            throw new IOException("No hay cómo guardar JPG en esta computadora.");
        }
        ImageWriter w = it.next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            w.setOutput(out);
            ImageWriteParam param = w.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(calidad);
            w.write(null, new IIOImage(img, null, null), param);
        } finally {
            w.dispose();
        }
        return bytes.toByteArray();
    }

    // ------------------------------------------------------------------ todo junto
    /** Lo que salió al terminar. */
    record Resultado(File zip, List<Parte> partes, boolean comprimido, long pesoOriginal, long pesoComprimido) {
    }

    /** Si hay hojas que solas pasan el límite: pregunta si seguir (true = seguir). */
    @FunctionalInterface
    interface Consulta {
        boolean seguir(Plan plan);
    }

    /**
     * Todo el trabajo: (comprimir si se pidió) → plan → guardar las partes en una carpeta temporal al lado del ZIP →
     * ZIP → borrar lo temporal. Si se cancela o algo falla, no queda nada a medias.
     *
     * @param planHecho el plan ya calculado para la vista previa (null = se calcula aquí). Solo sirve si se hizo con
     *                  el mismo archivo y el mismo peso; si se pidió comprimir, 'comprimido' es el PDF comprimido que
     *                  ya se preparó para la vista previa (o null).
     */
    static Resultado dividir(File entrada, String clave, long limite, Nivel nivel, String base, File zip,
            Plan planHecho, File comprimido, Consulta antesDeGuardar, Ui.Progreso p) throws IOException {
        File carpetaZip = zip.getAbsoluteFile().getParentFile();
        Files.createDirectories(carpetaZip.toPath());
        avisar(p, -1, "Preparando la carpeta de trabajo…");
        Path trabajo = Files.createTempDirectory(carpetaZip.toPath(), ".pdfsam_dividir_");
        File fuente = entrada;
        String claveFuente = clave;
        boolean seComprimio = false;
        long pesoComprimido = 0;
        try {
            double inicio = 0;
            if (nivel != null) {
                if (comprimido != null && comprimido.isFile()) {
                    fuente = comprimido;
                    claveFuente = null;
                    seComprimio = true;
                } else {
                    File tmp = trabajo.resolve("comprimido.pdf").toFile();
                    if (comprimir(entrada, clave, nivel, tmp, p, 0, 0.35)) {
                        fuente = tmp;
                        claveFuente = null;
                        seComprimio = true;
                        planHecho = null; // el plan de antes era del original
                    }
                }
                pesoComprimido = seComprimio ? fuente.length() : entrada.length();
                inicio = 0.35;
            }
            File partes = trabajo.resolve("partes").toFile();
            List<Parte> listas;
            avisar(p, -1, "Abriendo el PDF (" + textoPeso(fuente.length()) + ")… en un PDF grande este paso puede "
                    + "tardar y no se puede medir en %");
            try (PDDocument doc = Motor.abrir(fuente, claveFuente)) {
                avisar(p, inicio, "PDF abierto: " + miles(doc.getNumberOfPages()) + " hojas");
                Plan plan = planHecho != null && planHecho.limite() == limite
                        && planHecho.hojas() == doc.getNumberOfPages() ? planHecho :
                        planear(doc, limite, p, inicio, inicio + (1 - inicio) * 0.35);
                if (antesDeGuardar != null && !plan.pesadas().isEmpty() && !antesDeGuardar.seguir(plan)) {
                    throw new Cancelado();
                }
                double g0 = inicio + (1 - inicio) * 0.35;
                listas = guardarPartes(doc, plan, partes, base, p, g0, 0.92);
            }
            List<File> archivos = new ArrayList<>();
            for (Parte x : listas) {
                archivos.add(x.archivo());
            }
            empaquetarZip(archivos, zip, p, 0.92, 1);
            // dentro del ZIP los archivos se llaman igual: se devuelve la lista sin la carpeta temporal
            List<Parte> finales = new ArrayList<>();
            for (Parte x : listas) {
                finales.add(new Parte(new File(x.archivo().getName()), x.desde(), x.hasta(), x.peso()));
            }
            return new Resultado(zip, finales, seComprimio, entrada.length(), pesoComprimido);
        } finally {
            Lote.borrar(trabajo);
        }
    }
}
