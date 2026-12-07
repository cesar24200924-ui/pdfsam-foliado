/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import javafx.scene.Scene;
import javafx.scene.layout.Pane;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pdfsam.model.tool.Tool;
import org.sejda.sambox.pdmodel.PDDocument;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Las herramientas extra: que cada pantalla abra (con foto clara y oscura) y que el motor haga los trabajos. */
@org.junit.jupiter.api.Timeout(value = 5, unit = java.util.concurrent.TimeUnit.MINUTES)
class ExtrasTest {

    static final List<Tool> TODAS = List.of(new ExtrasTools.UnirOrganizar(), new ExtrasTools.Separar(),
            new ExtrasTools.Comprimir(), new ExtrasTools.Proteger(), new ExtrasTools.Desproteger(),
            new ExtrasTools.QuitarLinks(), new ExtrasTools.Reparar(), new ExtrasTools.Propiedades(),
            new ExtrasTools.LimpiarDatos(), new ExtrasTools.Recortar(), new ExtrasTools.Anotar(),
            new ExtrasTools.Firmas(), new ExtrasTools.Formulario(), new ExtrasTools.Ocr(), new ExtrasTools.PdfAWord(),
            new ExtrasTools.PdfAExcel(), new ExtrasTools.PdfAImagen(), new ExtrasTools.ImagenAPdf(),
            new ExtrasTools.Escanear(), new ExtrasTools.OfficeAPdf(), new ExtrasTools.Comparar(),
            new ExtrasTools.Leer());

    @BeforeAll
    static void iniciar() throws Exception {
        PantallasTest.iniciar();
        MotorTest.SALIDA.mkdirs();
        Ui.sinVentanasParaPrueba = true; // los avisos se anotan en vez de esperar un clic
    }

    @org.junit.jupiter.api.AfterAll
    static void terminar() throws Exception {
        Ui.sinVentanasParaPrueba = false;
        Files.writeString(new File(MotorTest.SALIDA, "extras_avisos.txt").toPath(),
                String.join("\n", Ui.AVISOS_PRUEBA));
    }

    static boolean hayMotor() {
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            System.out.println("SIN MOTOR: " + falta);
        }
        return falta == null;
    }

    static void darArchivos(Object panel, List<File> archivos) throws Exception {
        for (Class<?> c = panel.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals("recibir") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == List.class) {
                    m.setAccessible(true);
                    m.invoke(panel, archivos);
                    return;
                }
                if (m.getName().equals("cargar") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == File.class) {
                    m.setAccessible(true);
                    m.invoke(panel, archivos.get(0));
                    return;
                }
            }
        }
    }

    @Test
    void pantallas() throws Exception {
        File dir = Files.createTempDirectory("ex").toFile();
        File pdf = MotorTest.pdfDePrueba(dir, "acta.pdf");
        for (Tool t : TODAS) {
            Pane p = PantallasTest.enFx(t::panel);
            Scene s = PantallasTest.enFx(() -> PantallasTest.escena(p));
            Thread.sleep(400);
            PantallasTest.foto(s, "extra_" + t.id() + "_vacia.png");
            if (!t.id().equals("extra-imagenes") && !t.id().equals("extra-escanear")
                    && !t.id().equals("extra-office")) {
                PantallasTest.enFx(() -> {
                    try {
                        darArchivos(p, List.of(pdf));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                    return null;
                });
                Thread.sleep(2500);
                PantallasTest.foto(s, "extra_" + t.id() + ".png");
            }
            PantallasTest.enFx(() -> {
                s.getWindow().hide();
                return null;
            });
        }
    }

    @Test
    void pantallasOscuras() throws Exception {
        File dir = Files.createTempDirectory("exo").toFile();
        File pdf = MotorTest.pdfDePrueba(dir, "acta.pdf");
        for (String id : List.of("extra-unir", "extra-comprimir", "extra-comparar", "extra-anotar", "extra-leer")) {
            Tool modelo = TODAS.stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
            Tool t = modelo.getClass().getDeclaredConstructor().newInstance(); // pantalla nueva, sin escena
            Pane p = PantallasTest.enFx(t::panel);
            Scene s = PantallasTest.enFx(() -> {
                try {
                    return PantallasTest.escenaOscura(p);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            PantallasTest.enFx(() -> {
                try {
                    darArchivos(p, List.of(pdf));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
                return null;
            });
            Thread.sleep(2500);
            PantallasTest.foto(s, "oscuro_" + id + ".png");
            PantallasTest.enFx(() -> {
                s.getWindow().hide();
                return null;
            });
        }
    }

    @Test
    void unirYOrganizar() throws Exception {
        File dir = Files.createTempDirectory("un").toFile();
        File a = MotorTest.pdfDePrueba(dir, "a.pdf");
        File b = MotorTest.pdfDePrueba(dir, "b.pdf");
        UnirOrganizarPanel panel = PantallasTest.enFx(UnirOrganizarPanel::new);
        Scene s = PantallasTest.enFx(() -> PantallasTest.escena(panel));
        PantallasTest.enFx(() -> {
            panel.recibir(List.of(a, b));
            return null;
        });
        int n = PantallasTest.esperar(panel::cuantasHojasParaPrueba, v -> v == 10, 20000);
        assertEquals(10, n);
        Thread.sleep(2000);
        PantallasTest.foto(s, "pantalla_unir.png");
        File salida = new File(dir, "unido.pdf");
        panel.guardarParaPrueba(salida);
        try (PDDocument d = Motor.abrir(salida, null)) {
            assertEquals(10, d.getNumberOfPages());
        }
    }

    @Test
    void unirQuitarYVolverASubir() throws Exception {
        File dir = Files.createTempDirectory("un2").toFile();
        File a = MotorTest.pdfDePrueba(dir, "a.pdf");
        File b = MotorTest.pdfDePrueba(dir, "b.pdf");
        UnirOrganizarPanel panel = PantallasTest.enFx(UnirOrganizarPanel::new);
        PantallasTest.enFx(() -> PantallasTest.escena(panel));
        PantallasTest.enFx(() -> {
            panel.recibir(List.of(a, b));
            return null;
        });
        PantallasTest.esperar(panel::cuantasHojasParaPrueba, v -> v == 10, 20000);
        // quitar los dos PDF
        PantallasTest.enFx(() -> {
            panel.quitarPdfParaPrueba(a);
            panel.quitarPdfParaPrueba(b);
            return null;
        });
        assertEquals(0, (int) PantallasTest.enFx(panel::cuantasHojasParaPrueba));
        // subir los mismos de nuevo y otros nuevos
        File c = MotorTest.pdfDePrueba(dir, "c.pdf");
        PantallasTest.enFx(() -> {
            panel.recibir(List.of(a, c));
            return null;
        });
        int n = PantallasTest.esperar(panel::cuantasHojasParaPrueba, v -> v == 10, 20000);
        assertEquals(10, n);
        // mover la hoja 10 a la posición 1
        PantallasTest.enFx(() -> {
            panel.colocarEnParaPrueba(9, 1);
            return null;
        });
        String orden = PantallasTest.enFx(panel::ordenParaPrueba).toString();
        assertTrue(orden.startsWith("c:5,a:1"), orden);
        assertEquals(10, (int) PantallasTest.enFx(panel::cuantasHojasParaPrueba));
    }

    @Test
    void motorResponde() throws Exception {
        Assumptions.assumeTrue(hayMotor());
        Object r = MotorExtra.consultar("ayudas.hola", Map.of());
        System.out.println("MOTOR: " + r);
        assertTrue(r != null);
    }

    @Test
    void trabajosDeUnPaso() throws Exception {
        Assumptions.assumeTrue(hayMotor());
        File dir = Files.createTempDirectory("tp").toFile();
        File pdf = MotorTest.pdfDePrueba(dir, "acta.pdf");
        StringBuilder informe = new StringBuilder();
        List<Object[]> casos = List.of(new Object[] { "comprimir", ".pdf" }, new Object[] { "links", ".pdf" },
                new Object[] { "reparar", ".pdf" }, new Object[] { "limpiar", ".pdf" },
                new Object[] { "word", ".docx" }, new Object[] { "excel", ".xlsx" }, new Object[] { "imagen", ".zip" },
                new Object[] { "ocr", ".pdf" });
        for (Object[] c : casos) {
            String cual = (String) c[0];
            HerramientaSimple h = PantallasTest.enFx(() -> switch (cual) {
                case "comprimir" -> new ExtrasSimples.Comprimir();
                case "links" -> new ExtrasSimples.QuitarLinks();
                case "reparar" -> new ExtrasSimples.Reparar();
                case "limpiar" -> new ExtrasSimples.LimpiarDatos();
                case "word" -> new ExtrasSimples.PdfAWord();
                case "excel" -> new ExtrasSimples.PdfAExcel();
                case "imagen" -> new ExtrasSimples.PdfAImagen();
                default -> new ExtrasSimples.Ocr();
            });
            File salida = new File(dir, "salida_" + cual + c[1]);
            try {
                h.trabajarParaPrueba(pdf, salida, null);
                informe.append(cual).append(": ").append(salida.isFile() ? salida.length() + " bytes" : "SIN ARCHIVO")
                        .append('\n');
            } catch (Exception e) {
                informe.append(cual).append(": ERROR ").append(e).append('\n');
            }
        }
        System.out.println("TRABAJOS:\n" + informe);
        Files.writeString(new File(MotorTest.SALIDA, "extras_trabajos.txt").toPath(), informe.toString());
        assertTrue(new File(dir, "salida_comprimir.pdf").isFile(), informe.toString());
        assertTrue(new File(dir, "salida_word.docx").isFile(), informe.toString());
        assertTrue(new File(dir, "salida_excel.xlsx").isFile(), informe.toString());
        File zip = new File(dir, "salida_imagen.zip");
        assertTrue(zip.isFile(), informe.toString());
        try (ZipFile z = new ZipFile(zip)) {
            assertEquals(5, z.size());
        }
    }

    @Test
    void comparar() throws Exception {
        Assumptions.assumeTrue(hayMotor());
        File dir = Files.createTempDirectory("cm").toFile();
        File a = MotorTest.pdfDePrueba(dir, "antes.pdf");
        File b = new File(dir, "ahora.pdf");
        try (PDDocument d = Motor.abrir(a, null)) {
            d.removePage(1);
            d.writeTo(b);
        }
        CompararPanel panel = PantallasTest.enFx(CompararPanel::new);
        Scene s = PantallasTest.enFx(() -> PantallasTest.escena(panel));
        PantallasTest.enFx(() -> {
            panel.compararParaPrueba(a, b);
            return null;
        });
        int n = PantallasTest.esperar(panel::cambiosParaPrueba, v -> v > 0, 60000);
        Thread.sleep(1500);
        PantallasTest.foto(s, "pantalla_comparar.png");
        assertTrue(n > 0);
    }

    /** Dividir por MB con más de 2.000 hojas: lista de partes + barra de colores (y foto de la línea verde). */
    @Test
    void dividirGigante() throws Exception {
        File dir = Files.createTempDirectory("dg").toFile();
        File pdf = new File(dir, "gigante.pdf");
        try (PDDocument d = new PDDocument()) {
            for (int k = 1; k <= 2300; k++) {
                org.sejda.sambox.pdmodel.PDPage p = new org.sejda.sambox.pdmodel.PDPage(
                        org.sejda.sambox.pdmodel.common.PDRectangle.LETTER);
                d.addPage(p);
                try (var cs = new org.sejda.sambox.pdmodel.PDPageContentStream(d, p)) {
                    cs.beginText();
                    cs.setFont(org.sejda.sambox.pdmodel.font.PDType1Font.HELVETICA(), 11);
                    cs.newLineAtOffset(60, 700);
                    for (int r = 0; r < 25; r++) {
                        cs.showText("Hoja " + k + " renglon " + r + " " + Long.toHexString(k * 7919L * (r + 3)));
                        cs.newLineAtOffset(0, -14);
                    }
                    cs.endText();
                }
            }
            d.writeTo(pdf);
        }
        DividirPanel panel = PantallasTest.enFx(DividirPanel::new);
        Scene s = PantallasTest.enFx(() -> PantallasTest.escena(panel));
        PantallasTest.enFx(() -> {
            panel.recibir(List.of(pdf));
            panel.verPartesParaPrueba("0,5");
            return null;
        });
        Thread.sleep(300);
        PantallasTest.foto(s, "pantalla_dividir_avance.png");
        Dividir.Plan plan = PantallasTest.esperar(panel::planParaPrueba, p -> p != null, 120000);
        Thread.sleep(1500);
        PantallasTest.foto(s, "pantalla_dividir_gigante.png");
        assertTrue(plan != null && plan.cantidad() > 1, "partes: " + (plan == null ? "ninguna" : plan.cantidad()));
        assertEquals(2300, plan.hojas());
    }
}
