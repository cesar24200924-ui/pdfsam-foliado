/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import org.junit.jupiter.api.Test;
import org.sejda.sambox.cos.COSName;
import org.sejda.sambox.cos.COSStream;
import org.sejda.sambox.pdmodel.PDDocument;
import org.sejda.sambox.pdmodel.PDPage;
import org.sejda.sambox.pdmodel.PDPageContentStream;
import org.sejda.sambox.pdmodel.common.PDRectangle;
import org.sejda.sambox.pdmodel.font.PDType1Font;
import org.sejda.sambox.pdmodel.graphics.image.JPEGFactory;
import org.sejda.sambox.pdmodel.graphics.image.LosslessFactory;
import org.sejda.sambox.pdmodel.graphics.image.PDImageXObject;
import org.sejda.sambox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.sejda.sambox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pruebas de Dividir por MB: nombres, plan, peso real de cada parte, ZIP y compresión. */
class DividirTest {

    /** Ruido de colores: una imagen que casi no se puede comprimir (pesa lo que pesa). */
    static BufferedImage ruido(int w, int h, long semilla) {
        Random r = new Random(semilla);
        BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                b.setRGB(x, y, r.nextInt(0xffffff));
            }
        }
        return b;
    }

    /**
     * Un PDF "escaneado": cada hoja con su propia imagen pesada, un logo grande COMPARTIDO por todas las hojas, un
     * marcador en la primera hoja y (si se pide) una hoja enorme en la posición 'enorme'.
     */
    static File pdfPesado(File carpeta, String nombre, int hojas, int enorme) throws Exception {
        File f = new File(carpeta, nombre);
        try (PDDocument d = new PDDocument()) {
            PDImageXObject logo = JPEGFactory.createFromImage(ruido(420, 420, 7), 0.9f);
            PDDocumentOutline indice = new PDDocumentOutline();
            for (int i = 0; i < hojas; i++) {
                PDPage p = new PDPage(PDRectangle.LETTER);
                d.addPage(p);
                int lado = i == enorme ? 1500 : 360;
                PDImageXObject img = JPEGFactory.createFromImage(ruido(lado, lado, 100 + i), 0.9f);
                try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                    cs.drawImage(img, 50, 250, 400, 400);
                    cs.drawImage(logo, 450, 700, 80, 80);
                    cs.beginText();
                    cs.setFont(PDType1Font.HELVETICA(), 24);
                    cs.newLineAtOffset(60, 200);
                    cs.showText("HOJA " + (i + 1));
                    cs.endText();
                }
                if (i == 0) {
                    PDOutlineItem m = new PDOutlineItem();
                    m.setTitle("Inicio");
                    m.setDestination(p);
                    indice.addLast(m);
                }
            }
            d.getDocumentCatalog().setDocumentOutline(indice);
            d.writeTo(f);
        }
        return f;
    }

    @Test
    void nombresComoCuriosity() {
        assertEquals("balanza parte 1", Dividir.nombreParte("balanza", 1));
        assertEquals("BALANZA PARTE 2", Dividir.nombreParte("BALANZA", 2));
        assertEquals("Balanza Parte 3", Dividir.nombreParte("Balanza", 3));
        assertEquals("bAlanza Parte 1", Dividir.nombreParte("bAlanza", 1));
        assertEquals("ACTA 2024 PARTE 1", Dividir.nombreParte("ACTA 2024", 1));
        assertEquals("08011990 Parte 1", Dividir.nombreParte("08011990", 1)); // sin letras: como Curiosity
        assertEquals("balanza partes.zip", Dividir.nombreZip("balanza"));
        assertEquals("BALANZA PARTES.zip", Dividir.nombreZip("BALANZA"));
        assertEquals("Balanza Partes.zip", Dividir.nombreZip("Balanza"));
        assertEquals("año ñandú parte 1", Dividir.nombreParte("año ñandú", 1));
        assertEquals("a_b_c", Dividir.limpiarNombre("a/b:c"));
        assertEquals("archivo", Dividir.limpiarNombre("  ..  "));
        assertEquals("acta", Dividir.limpiarNombre(" acta. "));
    }

    @Test
    void pesoEscrito() {
        assertEquals(10 * Dividir.MB, Dividir.limite("10"));
        assertEquals((long) (9.5 * Dividir.MB), Dividir.limite("9,5"));
        assertEquals((long) (9.5 * Dividir.MB), Dividir.limite("9.5"));
        assertNull(Dividir.limite(""));
        assertNull(Dividir.limite("0"));
        assertNull(Dividir.limite("abc"));
        assertEquals("1,5 MB", Dividir.textoPeso(1536 * 1024));
        assertEquals("512 B", Dividir.textoPeso(512));
    }

    @Test
    void dividePorPesoRealYEmpaqueta() throws Exception {
        File dir = Files.createTempDirectory("dv").toFile();
        File pdf = pdfPesado(dir, "balanza.pdf", 24, -1);
        long limite = 2 * Dividir.MB;
        assertTrue(pdf.length() > 2 * limite, "el PDF de prueba tiene que pesar bastante: " + pdf.length());
        File zip = new File(dir, Dividir.nombreZip("balanza"));
        Dividir.Resultado r = Dividir.dividir(pdf, null, limite, null, "balanza", zip, null, null, null, null);
        assertTrue(zip.isFile());
        assertTrue(r.partes().size() >= 3, "partes: " + r.partes().size());
        // las hojas van todas, en orden y sin repetir
        int siguiente = 0;
        for (Dividir.Parte x : r.partes()) {
            assertEquals(siguiente, x.desde());
            siguiente = x.hasta() + 1;
            assertTrue(x.peso() <= limite, x.archivo().getName() + " pesa " + x.peso());
        }
        assertEquals(24, siguiente);
        // el ZIP: los nombres, el peso real y los PDF guardados tal cual (sin volver a comprimir)
        File fuera = new File(dir, "fuera");
        fuera.mkdirs();
        try (ZipFile z = new ZipFile(zip)) {
            List<String> nombres = new ArrayList<>();
            z.stream().forEach(e -> nombres.add(e.getName()));
            assertEquals(r.partes().size(), nombres.size());
            for (int i = 0; i < nombres.size(); i++) {
                String n = "balanza parte " + (i + 1) + ".pdf";
                assertTrue(nombres.contains(n), nombres.toString());
                ZipEntry e = z.getEntry(n);
                assertEquals(ZipEntry.STORED, e.getMethod());
                assertTrue(e.getSize() <= limite);
                File sacado = new File(fuera, n);
                try (var in = z.getInputStream(e)) {
                    Files.copy(in, sacado.toPath());
                }
                Dividir.Parte x = r.partes().get(i);
                assertEquals(x.hojas(), Motor.contarHojas(sacado, null));
            }
        }
        // la primera parte conserva el marcador de su hoja
        try (PDDocument d = Motor.abrir(new File(fuera, "balanza parte 1.pdf"), null)) {
            assertNotNull(d.getDocumentCatalog().getDocumentOutline());
            assertTrue(d.getDocumentCatalog().getDocumentOutline().hasChildren());
            assertTrue(MotorTest.texto(new File(fuera, "balanza parte 1.pdf")).contains("HOJA 1"));
        }
        // no queda la carpeta temporal al lado del ZIP
        File[] restos = dir.listFiles((d, n) -> n.startsWith(".pdfsam_dividir_") || n.endsWith(".tmp"));
        assertEquals(0, restos == null ? 0 : restos.length);
    }

    @Test
    void elPlanCuentaUnaSolaVezLoCompartido() throws Exception {
        File dir = Files.createTempDirectory("dv").toFile();
        File pdf = pdfPesado(dir, "acta.pdf", 10, -1);
        try (PDDocument d = Motor.abrir(pdf, null)) {
            // limite enorme: todo cabe en una parte, y lo que se calcula se parece al peso del archivo completo
            Dividir.Plan p = Dividir.planear(d, 500 * Dividir.MB, null, 0, 1);
            assertEquals(1, p.cantidad());
            assertEquals(10, p.partes().get(0).size());
            long calculado = p.pesos().get(0);
            assertTrue(calculado < pdf.length() * 1.3 && calculado > pdf.length() * 0.7,
                    "calculado " + calculado + " vs real " + pdf.length());
        }
    }

    @Test
    void hojaQueSolaPasaElLimiteVaSola() throws Exception {
        File dir = Files.createTempDirectory("dv").toFile();
        File pdf = pdfPesado(dir, "PLANILLA.pdf", 8, 3);
        long limite = (long) (1.5 * Dividir.MB);
        try (PDDocument d = Motor.abrir(pdf, null)) {
            Dividir.Plan p = Dividir.planear(d, limite, null, 0, 1);
            assertEquals(Set.of(3), p.pesadas());
            int k = p.parteDe(3);
            assertEquals(List.of(3), p.partes().get(k));
        }
        // con "avisarme" y la respuesta "no": no se guarda nada
        File zip = new File(dir, Dividir.nombreZip("PLANILLA"));
        assertThrows(Dividir.Cancelado.class, () -> Dividir.dividir(pdf, null, limite, null, "PLANILLA", zip, null,
                null, plan -> false, null));
        assertFalse(zip.exists());
        // y si se sigue, la hoja pesada sale sola en su parte
        Dividir.Resultado r = Dividir.dividir(pdf, null, limite, null, "PLANILLA", zip, null, null, plan -> true,
                null);
        assertTrue(r.partes().stream().anyMatch(x -> x.desde() == 3 && x.hasta() == 3 && x.peso() > limite));
        assertTrue(r.partes().stream().filter(x -> x.hojas() > 1).allMatch(x -> x.peso() <= limite));
        assertTrue(r.partes().get(0).archivo().getName().startsWith("PLANILLA PARTE 1"));
    }

    @Test
    void comprimirAchicaLasImagenesGrandesUnaSolaVez() throws Exception {
        File dir = Files.createTempDirectory("dv").toFile();
        File pdf = new File(dir, "escaneo.pdf");
        // una imagen grande sin pérdida (como un escaneo) usada en 3 hojas
        BufferedImage grande = new BufferedImage(2600, 3400, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = grande.createGraphics();
        g.setPaint(new GradientPaint(0, 0, Color.WHITE, 2600, 3400, new Color(30, 60, 160)));
        g.fillRect(0, 0, 2600, 3400);
        g.setColor(Color.BLACK);
        for (int y = 100; y < 3400; y += 60) {
            g.drawString("Linea de texto escaneado numero " + y, 120, y);
        }
        g.dispose();
        try (PDDocument d = new PDDocument()) {
            PDImageXObject img = LosslessFactory.createFromImage(grande);
            for (int i = 0; i < 3; i++) {
                PDPage p = new PDPage(PDRectangle.LETTER);
                d.addPage(p);
                try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                    cs.drawImage(img, 0, 0, 612, 792);
                }
            }
            d.writeTo(pdf);
        }
        File salida = new File(dir, "comprimido.pdf");
        assertTrue(Dividir.comprimir(pdf, null, Dividir.Nivel.MEDIA, salida, null, 0, 1));
        assertTrue(salida.length() < pdf.length() / 2, pdf.length() + " -> " + salida.length());
        try (PDDocument d = Motor.abrir(salida, null)) {
            assertEquals(3, d.getNumberOfPages());
            Set<COSStream> mascaras = Collections.newSetFromMap(new IdentityHashMap<>());
            List<COSStream> imagenes = Dividir.imagenesDe(d, mascaras);
            assertEquals(1, imagenes.size(), "la imagen compartida sigue siendo una sola");
            COSStream s = imagenes.get(0);
            assertEquals(COSName.DCT_DECODE, s.getDictionaryObject(COSName.FILTER));
            assertTrue(Math.max(s.getInt(COSName.WIDTH, 0), s.getInt(COSName.HEIGHT, 0)) <= Dividir.Nivel.MEDIA.ladoObjetivo);
        }
        // y se ve (se puede dibujar la hoja)
        MotorTest.imagenes(salida, "dividir_comprimido");
    }

    @Test
    void conCompresionSalenMenosPartes() throws Exception {
        File dir = Files.createTempDirectory("dv").toFile();
        File pdf = new File(dir, "fotos.pdf");
        try (PDDocument d = new PDDocument()) {
            for (int i = 0; i < 6; i++) {
                BufferedImage b = new BufferedImage(2200, 2200, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = b.createGraphics();
                g.setPaint(new GradientPaint(0, 0, new Color(20 * i, 90, 200), 2200, 2200, Color.YELLOW));
                g.fillRect(0, 0, 2200, 2200);
                g.dispose();
                PDPage p = new PDPage(PDRectangle.LETTER);
                d.addPage(p);
                try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                    cs.drawImage(LosslessFactory.createFromImage(b), 0, 100, 612, 612);
                }
            }
            d.writeTo(pdf);
        }
        long limite = Math.max(Dividir.MB / 5, pdf.length() / 3);
        Dividir.Resultado sin = Dividir.dividir(pdf, null, limite, null, "fotos", new File(dir, "a.zip"), null, null,
                null, null);
        Dividir.Resultado con = Dividir.dividir(pdf, null, limite, Dividir.Nivel.MEDIA, "fotos",
                new File(dir, "b.zip"), null, null, null, null);
        assertTrue(con.comprimido());
        assertTrue(con.partes().size() < sin.partes().size(), sin.partes().size() + " vs " + con.partes().size());
    }
}
