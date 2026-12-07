/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Pane;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Abre las dos pantallas con un PDF y guarda una foto para revisarlas a ojo. */
class PantallasTest {

    @BeforeAll
    static void iniciar() throws Exception {
        CountDownLatch l = new CountDownLatch(1);
        try {
            Platform.startup(l::countDown);
        } catch (IllegalStateException e) {
            l.countDown();
        }
        assertTrue(l.await(20, TimeUnit.SECONDS));
    }

    static <T> T enFx(Supplier<T> s) throws Exception {
        AtomicReference<T> r = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();
        CountDownLatch l = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                r.set(s.get());
            } catch (Throwable t) {
                err.set(t);
            } finally {
                l.countDown();
            }
        });
        assertTrue(l.await(30, TimeUnit.SECONDS));
        if (err.get() != null) {
            throw new AssertionError(err.get());
        }
        return r.get();
    }

    /** Para pasos que terminan en un hilo aparte (Ui.enSegundoPlano): reintenta hasta que "listo" sea cierto o
     * se acabe el tiempo, en vez de una espera fija (más firme en una CI con carga variable). */
    static <T> T esperar(Supplier<T> s, java.util.function.Predicate<T> listo, int maxMs) throws Exception {
        long fin = System.currentTimeMillis() + maxMs;
        T v = enFx(s);
        while (!listo.test(v) && System.currentTimeMillis() < fin) {
            Thread.sleep(150);
            v = enFx(s);
        }
        return v;
    }

    static void foto(Scene escena, String nombre) throws Exception {
        WritableImage img = enFx(() -> escena.snapshot(null));
        MotorTest.SALIDA.mkdirs();
        // sin SwingFXUtils: se copia píxel por píxel
        int w = (int) img.getWidth(), h = (int) img.getHeight();
        var b = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                b.setRGB(x, y, img.getPixelReader().getArgb(x, y));
            }
        }
        ImageIO.write(b, "png", new File(MotorTest.SALIDA, nombre));
    }

    static Scene escenaOscura(Pane p) throws Exception {
        Scene s = escena(p);
        File temas = new File("../../pdfsam-themes/src/main/resources/themes/dark");
        for (String css : List.of("colors.css", "theme.css")) {
            File f = new File(temas, css);
            if (f.isFile()) {
                s.getStylesheets().add(f.toURI().toString());
            }
        }
        return s;
    }

    static Scene escena(Pane p) {
        Scene s = new Scene(p, 1400, 860);
        // el tema claro de PDFsam (leído de su carpeta, así las fotos se ven como en el programa)
        File temas = new File("../../pdfsam-themes/src/main/resources/themes/light");
        for (String css : List.of("colors.css", "theme.css", "tooltip.css", "progress.css", "list.css", "dialogs.css",
                "combo.css", "scrollbars.css", "table.css", "theme.last.css")) {
            File f = new File(temas, css);
            if (f.isFile()) {
                s.getStylesheets().add(f.toURI().toString());
            }
        }
        p.getStyleClass().addAll("pdfsam-container", "content-pane");
        // en una ventana de verdad (así la pantalla se dibuja completa antes de cada foto)
        javafx.stage.Stage st = new javafx.stage.Stage();
        st.setScene(s);
        st.show();
        return s;
    }

    @Test
    void foliar() throws Exception {
        File dir = Files.createTempDirectory("pp").toFile();
        File pdf = MotorTest.pdfDePrueba(dir, "acta.pdf");
        FoliarPanel panel = enFx(FoliarPanel::new);
        Scene s = enFx(() -> escena(panel));
        foto(s, "pantalla_foliar_vacia.png");
        enFx(() -> {
            panel.recibir(List.of(pdf));
            return null;
        });
        Thread.sleep(1500);
        foto(s, "pantalla_foliar.png");
        Thread.sleep(2500);
        foto(s, "pantalla_foliar.png");
        foto(s, "manual_foliar.png");
        enFx(() -> {
            panel.opcionesParaPrueba();
            return null;
        });
        Thread.sleep(1500);
        foto(s, "pantalla_foliar_letras.png"); // acomoda la pantalla (sin ventana solo se acomoda al tomar la foto)
        Thread.sleep(2500);
        foto(s, "pantalla_foliar_letras.png");
        foto(s, "manual_foliar_personalizar.png");
        assertNull(null);
    }

    @Test
    void indexar() throws Exception {
        File dir = Files.createTempDirectory("pp").toFile();
        File sub = new File(dir, "Expediente");
        sub.mkdirs();
        MotorTest.pdfDePrueba(sub, "08011990123456 REQUERIMIENTO.pdf");
        MotorTest.pdfDePrueba(sub, "08011990999999 ACTA.pdf");
        IndexarPanel panel = enFx(IndexarPanel::new);
        Scene s = enFx(() -> escena(panel));
        foto(s, "pantalla_indexar.png");
        enFx(() -> {
            panel.recibir(List.of(sub));
            return null;
        });
        Thread.sleep(1500);
        foto(s, "pantalla_indexar.png");
        Thread.sleep(2500);
        foto(s, "pantalla_indexar.png");
        foto(s, "manual_indexar.png");

        // agarrar la leyenda de arriba a la derecha con el ratón y arrastrarla (como lo haría una persona)
        List<Motor.Marco> marcos = enFx(panel::marcosParaPrueba);
        Motor.Marco der = marcos.stream().filter(m -> m.leyenda() == 2).findFirst().orElseThrow();
        javafx.scene.image.ImageView img = enFx(() -> panelVista(panel).imagenParaPrueba());
        float[] t = enFx(() -> panelVista(panel).tamanoHoja());
        double w = enFx(() -> img.getBoundsInLocal().getWidth()), h = enFx(() -> img.getBoundsInLocal().getHeight());
        double lx = (der.x0() + der.x1()) / 2 / t[0] * w, ly = (der.y0() + der.y1()) / 2 / t[1] * h;
        enFx(() -> {
            raton(img, javafx.scene.input.MouseEvent.MOUSE_MOVED, lx, ly, false);
            return null;
        });
        assertTrue(enFx(() -> img.getCursor()) == javafx.scene.Cursor.OPEN_HAND, "al pasar encima sale la manito");
        foto(s, "indexar_leyenda_encima.png");
        enFx(() -> {
            raton(img, javafx.scene.input.MouseEvent.MOUSE_PRESSED, lx, ly, true);
            raton(img, javafx.scene.input.MouseEvent.MOUSE_DRAGGED, lx - 120, ly + 60, true);
            return null;
        });
        Motor.Marco agarrada = enFx(panel::agarradaParaPrueba);
        assertTrue(agarrada != null && agarrada.leyenda() == 2, "agarró la leyenda de arriba a la derecha");
        foto(s, "indexar_leyenda_arrastrando.png");
    }

    @Test
    void avisoConTemaOscuro() throws Exception {
        for (boolean oscuro : new boolean[] { true, false }) {
            Scene s = enFx(() -> {
                javafx.scene.control.ButtonType b1 = new javafx.scene.control.ButtonType("Solo en esta hoja",
                        javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
                javafx.scene.control.ButtonType b2 = new javafx.scene.control.ButtonType("En todas las hojas",
                        javafx.scene.control.ButtonBar.ButtonData.OTHER);
                javafx.scene.control.Alert a = new javafx.scene.control.Alert(
                        javafx.scene.control.Alert.AlertType.CONFIRMATION,
                        "¿La muevo solo en esta hoja o en todas las hojas?", b1, b2,
                        javafx.scene.control.ButtonType.CANCEL);
                a.setHeaderText("Mover \"Arriba a la izquierda\"");
                javafx.scene.control.DialogPane d = a.getDialogPane();
                Ui.estiloDialogo(d);
                javafx.scene.layout.StackPane caja = new javafx.scene.layout.StackPane(d);
                try {
                    Scene sc = oscuro ? escenaOscura(caja) : escena(caja);
                    sc.getWindow().setWidth(620);
                    sc.getWindow().setHeight(260);
                    return sc;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(800);
            foto(s, oscuro ? "oscuro_aviso.png" : "claro_aviso.png");
        }
    }

    static VistaPrevia panelVista(javafx.scene.Parent p) {
        for (javafx.scene.Node n : p.lookupAll("*")) {
            if (n instanceof VistaPrevia v) {
                return v;
            }
        }
        throw new AssertionError("sin vista previa");
    }

    /** Un evento del ratón en (x, y) de la imagen. */
    static void raton(javafx.scene.Node n, javafx.event.EventType<javafx.scene.input.MouseEvent> tipo, double x,
            double y, boolean apretado) {
        var p = n.localToScene(x, y);
        var sc = n.localToScreen(x, y);
        javafx.event.Event.fireEvent(n, new javafx.scene.input.MouseEvent(tipo, p.getX(), p.getY(),
                sc == null ? 0 : sc.getX(), sc == null ? 0 : sc.getY(), javafx.scene.input.MouseButton.PRIMARY, 1,
                false, false, false, false, apretado, false, false, true, false, false, null));
    }

    @Test
    void girar() throws Exception {
        File dir = Files.createTempDirectory("pp").toFile();
        File pdf = MotorTest.pdfDePrueba(dir, "acta.pdf");
        GirarPanel panel = enFx(GirarPanel::new);
        Scene s = enFx(() -> escena(panel));
        foto(s, "pantalla_girar.png");
        enFx(() -> {
            panel.recibir(List.of(pdf));
            return null;
        });
        Thread.sleep(1500);
        foto(s, "pantalla_girar.png");
        Thread.sleep(3000);
        foto(s, "pantalla_girar.png");
        foto(s, "manual_girar.png");
        enFx(() -> {
            panel.paraPrueba();
            return null;
        });
        Thread.sleep(1500);
        foto(s, "manual_girar_eligiendo.png");
        Thread.sleep(2500);
        foto(s, "manual_girar_eligiendo.png");
    }

    @Test
    void dividir() throws Exception {
        File dir = Files.createTempDirectory("pp").toFile();
        File pdf = DividirTest.pdfPesado(dir, "balanza.pdf", 18, 5);
        DividirPanel panel = enFx(DividirPanel::new);
        Scene s = enFx(() -> escena(panel));
        foto(s, "pantalla_dividir_vacia.png");
        enFx(() -> {
            panel.recibir(List.of(pdf));
            return null;
        });
        Thread.sleep(1500);
        foto(s, "pantalla_dividir.png");
        Thread.sleep(2000);
        foto(s, "pantalla_dividir.png");
        foto(s, "manual_dividir.png");
        // de fábrica la vista previa de las partes está apagada: no se calcula nada
        assertNull(panel.planParaPrueba());
        enFx(() -> {
            panel.verPartesParaPrueba("1,5");
            return null;
        });
        Dividir.Plan plan = esperar(panel::planParaPrueba, java.util.Objects::nonNull, 90000);
        org.junit.jupiter.api.Assertions.assertNotNull(plan, "no se calculó el plan de las partes");
        assertTrue(plan.cantidad() >= 3, "partes: " + plan.cantidad());
        assertTrue(plan.pesadas().contains(5), "la hoja 6 sola pasa el límite");
        Thread.sleep(1500);
        foto(s, "pantalla_dividir_partes.png");
        Thread.sleep(1500);
        foto(s, "pantalla_dividir_partes.png");
        foto(s, "manual_dividir_partes.png");

        // tema oscuro: que se lea igual
        DividirPanel oscuro = enFx(DividirPanel::new);
        Scene so = enFx(() -> {
            try {
                return escenaOscura(oscuro);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        enFx(() -> {
            oscuro.recibir(List.of(pdf));
            oscuro.verPartesParaPrueba("1,5");
            return null;
        });
        esperar(oscuro::planParaPrueba, java.util.Objects::nonNull, 90000);
        Thread.sleep(1500);
        foto(so, "oscuro_dividir.png");
        Thread.sleep(1500);
        foto(so, "oscuro_dividir.png");
    }

    @Test
    void manual() throws Exception {
        ManualPanel panel = enFx(ManualPanel::new);
        Scene s = enFx(() -> escena(panel));
        foto(s, "pantalla_manual.png");
        Thread.sleep(1000);
        foto(s, "pantalla_manual.png");
        enFx(() -> {
            panel.ir("girar");
            return null;
        });
        Thread.sleep(500);
        foto(s, "pantalla_manual_girar.png");
        enFx(() -> {
            panel.ir("dividir");
            return null;
        });
        Thread.sleep(500);
        foto(s, "pantalla_manual_dividir.png");
    }

    @Test
    void manualConTemaOscuro() throws Exception {
        ManualPanel panel = enFx(ManualPanel::new);
        Scene s = enFx(() -> {
            try {
                return escenaOscura(panel);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(800);
        enFx(() -> {
            panel.ir("faq");
            return null;
        });
        Thread.sleep(800);
        foto(s, "pantalla_manual_oscuro.png");
    }

    static Scene oscura(Pane p) throws Exception {
        return enFx(() -> {
            try {
                return escenaOscura(p);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void pantallasConTemaOscuro() throws Exception {
        File dir = Files.createTempDirectory("po").toFile();
        File pdf = MotorTest.pdfDePrueba(dir, "acta.pdf");
        FoliarPanel f = enFx(FoliarPanel::new);
        Scene sf = oscura(f);
        enFx(() -> {
            f.recibir(List.of(pdf));
            return null;
        });
        Thread.sleep(1500);
        enFx(() -> {
            f.opcionesParaPrueba();
            return null;
        });
        Thread.sleep(2500);
        foto(sf, "oscuro_foliar.png");

        File sub = new File(dir, "Expediente");
        sub.mkdirs();
        MotorTest.pdfDePrueba(sub, "08011990123456 REQUERIMIENTO.pdf");
        IndexarPanel x = enFx(IndexarPanel::new);
        Scene sx = oscura(x);
        enFx(() -> {
            x.recibir(List.of(sub));
            return null;
        });
        Thread.sleep(2500);
        foto(sx, "oscuro_indexar.png");

        GirarPanel g = enFx(GirarPanel::new);
        Scene sg = oscura(g);
        foto(sg, "oscuro_girar_vacio.png");
        enFx(() -> {
            g.recibir(List.of(pdf));
            return null;
        });
        Thread.sleep(1500);
        enFx(() -> {
            g.paraPrueba();
            return null;
        });
        Thread.sleep(2500);
        foto(sg, "oscuro_girar.png");
    }

    /** Mejora 5: en la pantalla de verdad (JavaFX), escribir un ejemplo arma solas las casillas. */
    @Test
    void foliarUsaEjemploDeFormato() throws Exception {
        FoliarPanel panel = enFx(FoliarPanel::new);
        enFx(() -> {
            panel.ejemploParaPrueba("FOLIO 1 DE 50 [UNO DE CINCUENTA]");
            return null;
        });
        OpcionesFolio o = enFx(panel::opciones);
        assertEquals("FOLIO ", o.prefijo);
        assertEquals(1, o.digitos);
        assertTrue(o.conTotal);
        assertEquals("DE", o.palabraDe);
        assertTrue(o.enLetras);
        assertEquals("FOLIO ", o.textoLetras);
    }

    /** Girar como Indexar: una carpeta entera va a la LISTA (no al giro masivo), se puede ir de un PDF a otro
     * y lo que se le hizo a cada uno se recuerda al volver. */
    @Test
    void girarVariosPdfRecuerdaLoDeCadaUno() throws Exception {
        File dir = Files.createTempDirectory("pglista").toFile();
        File sub = new File(dir, "Expediente");
        assertTrue(sub.mkdirs());
        // nombres numerados: la lista queda en orden alfabético, igual que el árbol de carpetas
        MotorTest.pdfDePrueba(sub, "01 primero.pdf");
        MotorTest.pdfDePrueba(sub, "02 segundo.pdf");
        MotorTest.pdfDePrueba(sub, "03 tercero.pdf");
        GirarPanel panel = enFx(GirarPanel::new);
        enFx(() -> escena(panel));
        enFx(() -> {
            panel.recibir(List.of(sub));
            return null;
        });
        Thread.sleep(1500);
        assertEquals(3, (int) enFx(panel::cuantosEnLista), "los 3 PDF de la carpeta van a la lista");
        assertEquals("01 primero.pdf", enFx(panel::nombreEnPantalla), "se muestra el primero de la lista");
        assertFalse(enFx(panel::tieneCambiosEnPantalla), "recién abierto, sin cambios");

        int antes = enFx(panel::cuantasHojasEnPantalla);
        assertTrue(antes > 1, "el PDF de prueba tiene varias hojas");
        enFx(() -> {
            panel.quitarPrimeraParaPrueba();
            return null;
        });
        assertEquals(antes - 1, (int) enFx(panel::cuantasHojasEnPantalla));
        assertTrue(enFx(panel::tieneCambiosEnPantalla));

        // cambiarse al segundo: está sin tocar
        enFx(() -> {
            panel.verParaPrueba(1);
            return null;
        });
        Thread.sleep(800);
        assertEquals("02 segundo.pdf", enFx(panel::nombreEnPantalla));
        assertEquals(antes, (int) enFx(panel::cuantasHojasEnPantalla), "el segundo está completo");
        assertFalse(enFx(panel::tieneCambiosEnPantalla), "el segundo está sin tocar");

        // volver al primero: sigue con su cambio
        enFx(() -> {
            panel.verParaPrueba(0);
            return null;
        });
        Thread.sleep(800);
        assertEquals("01 primero.pdf", enFx(panel::nombreEnPantalla));
        assertEquals(antes - 1, (int) enFx(panel::cuantasHojasEnPantalla), "se recordó lo que se le hizo");
        assertTrue(enFx(panel::tieneCambiosEnPantalla));
    }

    /** Enlace Indexar -> Girar -> Indexar: "Arreglar en Girar" manda la lista de Indexar a Girar (que queda
     * vacío antes de recibirla), y "Ir a Indexar" manda de vuelta lo ya arreglado, reemplazando lo que Indexar
     * tuviera cargado. */
    @Test
    void enlaceIndexarConGirar() throws Exception {
        File dir = Files.createTempDirectory("penlace1").toFile();
        File pdf = MotorTest.pdfDePrueba(dir, "acta.pdf");
        IndexarPanel indexar = enFx(IndexarPanel::new);
        GirarPanel girar = enFx(GirarPanel::new);
        enFx(() -> escena(indexar));
        enFx(() -> escena(girar));
        enFx(() -> {
            indexar.recibir(List.of(pdf));
            return null;
        });
        Thread.sleep(1000);
        assertEquals(0, (int) enFx(girar::cuantosEnLista), "Girar arranca vacío");

        enFx(() -> {
            indexar.arreglarEnGirarParaPrueba();
            return null;
        });
        Thread.sleep(1500);
        assertEquals(1, (int) enFx(girar::cuantosEnLista), "Indexar mandó su PDF a Girar");
        assertEquals("acta.pdf", enFx(girar::nombreEnPantalla));

        int antes = enFx(girar::cuantasHojasEnPantalla);
        enFx(() -> {
            girar.quitarPrimeraParaPrueba();
            return null;
        });
        assertEquals(antes - 1, (int) enFx(girar::cuantasHojasEnPantalla), "la hoja se quitó en Girar");

        String rutaOriginal = pdf.getAbsolutePath();
        enFx(() -> {
            girar.enviarAParaPrueba(IndexarTool.TOOL_ID);
            return null;
        });
        // ruta distinta del original: confirma que ya llegó el reemplazo de Girar (no el que Indexar ya tenía)
        List<File> vueltos = esperar(indexar::archivosParaPrueba,
                l -> l.size() == 1 && !l.get(0).getAbsolutePath().equals(rutaOriginal), 8000);
        assertEquals(1, vueltos.size(), "Indexar quedó solo con lo que mandó Girar. Fallos: "
                + enFx(girar::ultimosFallosEnvioParaPrueba));
        assertEquals(antes - 1, Motor.contarHojas(vueltos.get(0), null), "el PDF que volvió ya tiene la hoja quitada");
    }

    /** Girar abierto directo (sin pasar por Foliar) también puede mandar a Foliar: el botón "Ir a Foliar" no
     * depende de cómo se haya llegado a Girar. Con más de un PDF, Foliar solo abre el primero. */
    @Test
    void enlaceGirarDirectoConFoliar() throws Exception {
        File dir = Files.createTempDirectory("penlace2").toFile();
        File uno = MotorTest.pdfDePrueba(dir, "uno.pdf");
        File dos = MotorTest.pdfDePrueba(dir, "dos.pdf");
        GirarPanel girar = enFx(GirarPanel::new);
        FoliarPanel foliar = enFx(FoliarPanel::new);
        enFx(() -> escena(girar));
        enFx(() -> escena(foliar));

        // Girar se abre directo (nunca vino de Foliar ni de Indexar)
        enFx(() -> {
            girar.recibir(List.of(uno, dos));
            return null;
        });
        Thread.sleep(1500);
        assertEquals(2, (int) enFx(girar::cuantosEnLista));

        enFx(() -> {
            girar.enviarAParaPrueba(FoliarTool.TOOL_ID);
            return null;
        });
        File enFoliar = esperar(foliar::archivoParaPrueba, java.util.Objects::nonNull, 8000);
        assertNotNull(enFoliar, "Foliar debía recibir el primer PDF que mandó Girar. Fallos: "
                + enFx(girar::ultimosFallosEnvioParaPrueba));
        assertEquals("uno.pdf", enFoliar.getName(), "Foliar abrió el primero de los dos que llegaron");
    }

    /** El usuario reportó (2026-11-23) que un PDF que venía de un .RAR/.ZIP, arreglado en Girar y mandado a
     * Indexar con "Ir a Indexar", se guardaba SUELTO en vez de armar un solo comprimido con la misma estructura
     * de carpetas (como si se hubiera abierto el comprimido directo en Indexar). Esta prueba confirma que, tras
     * el enlace, Indexar reconstruye de qué comprimido venía cada PDF y en qué subcarpeta estaba. */
    @Test
    void enlaceGirarConIndexarConservaElComprimidoDeOrigen() throws Exception {
        File dir = Files.createTempDirectory("penlace3").toFile();
        File tmp = Files.createTempDirectory("penlace3_pdfs").toFile();
        File uno = MotorTest.pdfDePrueba(tmp, "uno.pdf");
        File dos = MotorTest.pdfDePrueba(tmp, "dos.pdf");
        File zip = new File(dir, "Expediente.zip");
        try (var z = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip.toPath()))) {
            z.putNextEntry(new java.util.zip.ZipEntry("Enero/uno.pdf"));
            Files.copy(uno.toPath(), z);
            z.closeEntry();
            z.putNextEntry(new java.util.zip.ZipEntry("Enero/dos.pdf"));
            Files.copy(dos.toPath(), z);
            z.closeEntry();
        }

        GirarPanel girar = enFx(GirarPanel::new);
        IndexarPanel indexar = enFx(IndexarPanel::new);
        enFx(() -> escena(girar));
        enFx(() -> escena(indexar));

        enFx(() -> {
            girar.recibir(List.of(zip));
            return null;
        });
        assertEquals(2, (int) esperar(girar::cuantosEnLista, n -> n == 2, 8000), "Girar abrió los 2 PDF del ZIP");

        enFx(() -> {
            girar.enviarAParaPrueba(IndexarTool.TOOL_ID);
            return null;
        });
        List<File> enIndexar = esperar(indexar::archivosParaPrueba, l -> l.size() == 2, 8000);
        assertEquals(2, enIndexar.size(), "Indexar debía recibir los 2 PDF. Fallos: "
                + enFx(girar::ultimosFallosEnvioParaPrueba));

        assertEquals(1, (int) enFx(indexar::abiertosParaPrueba),
                "Indexar debía reconstruir el ZIP de origen (no tratarlos como PDF sueltos)");
        List<String> relativas = enFx(indexar::relativasParaPrueba);
        assertTrue(relativas.stream().allMatch(r -> r.contains("_indexado.zip" + Lote.MARCA_ZIP + "/Enero/")),
                "cada PDF debía quedar marcado como venido de un ZIP, dentro de 'Enero': " + relativas);
    }

    /** Lo mismo que {@link #enlaceGirarConIndexarConservaElComprimidoDeOrigen}, pero al revés: Indexar abre el
     * ZIP directo y manda a Girar con "Arreglar en Girar" (mismo riesgo, dirección contraria). */
    @Test
    void enlaceIndexarConGirarConservaElComprimidoDeOrigen() throws Exception {
        File dir = Files.createTempDirectory("penlace4").toFile();
        File tmp = Files.createTempDirectory("penlace4_pdfs").toFile();
        File uno = MotorTest.pdfDePrueba(tmp, "uno.pdf");
        File dos = MotorTest.pdfDePrueba(tmp, "dos.pdf");
        File zip = new File(dir, "Expediente.zip");
        try (var z = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip.toPath()))) {
            z.putNextEntry(new java.util.zip.ZipEntry("Enero/uno.pdf"));
            Files.copy(uno.toPath(), z);
            z.closeEntry();
            z.putNextEntry(new java.util.zip.ZipEntry("Enero/dos.pdf"));
            Files.copy(dos.toPath(), z);
            z.closeEntry();
        }

        IndexarPanel indexar = enFx(IndexarPanel::new);
        GirarPanel girar = enFx(GirarPanel::new);
        enFx(() -> escena(indexar));
        enFx(() -> escena(girar));

        enFx(() -> {
            indexar.recibir(List.of(zip));
            return null;
        });
        List<File> enIndexar = esperar(indexar::archivosParaPrueba, l -> l.size() == 2, 8000);
        assertEquals(2, enIndexar.size(), "Indexar debía abrir los 2 PDF del ZIP");

        enFx(() -> {
            indexar.arreglarEnGirarParaPrueba();
            return null;
        });
        assertEquals(2, (int) esperar(girar::cuantosEnLista, n -> n == 2, 8000), "Girar recibió los 2 PDF");

        assertEquals(1, (int) enFx(girar::abiertosParaPrueba),
                "Girar debía reconstruir el ZIP de origen (no tratarlos como PDF sueltos)");
        List<String> relativas = enFx(girar::relativasParaPrueba);
        assertTrue(relativas.stream().allMatch(r -> r.contains("_girado.zip" + Lote.MARCA_ZIP + "/Enero/")),
                "cada PDF debía quedar marcado como venido de un ZIP, dentro de 'Enero': " + relativas);
    }
}
