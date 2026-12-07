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
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.pdfsam.ui.components.support.Style;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Ventanas y avisos sencillos, con palabras claras. */
final class Ui {
    private static File ultimaCarpeta;

    private Ui() {
    }

    static Window ventana(Node n) {
        return n == null || n.getScene() == null ? null : n.getScene().getWindow();
    }

    private static void preparar(Dialog<?> d, Node n, String titulo) {
        Window w = ventana(n);
        if (w != null) {
            d.initOwner(w);
        }
        d.setTitle(titulo);
        d.setResizable(true);
        d.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        d.getDialogPane().setMinWidth(420);
        estiloDialogo(d.getDialogPane());
    }

    /**
     * Solo para las pruebas automáticas: en vez de abrir avisos que esperan un clic (y dejarían la prueba pegada),
     * los anota en {@link #AVISOS_PRUEBA}. Las preguntas se contestan "Sí". En el programa siempre está apagado.
     */
    static volatile boolean sinVentanasParaPrueba;
    static final java.util.List<String> AVISOS_PRUEBA = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    private static boolean anotarParaPrueba(String tipo, String texto) {
        if (sinVentanasParaPrueba) {
            AVISOS_PRUEBA.add(tipo + ": " + texto);
            System.out.println("[" + tipo + "] " + texto);
            return true;
        }
        return false;
    }

    static void aviso(Node n, String texto) {
        if (anotarParaPrueba("AVISO", texto)) {
            return;
        }
        Alert a = new Alert(Alert.AlertType.WARNING, texto, ButtonType.OK);
        preparar(a, n, "Aviso");
        a.setHeaderText(null);
        a.showAndWait();
    }

    static void error(Node n, String texto) {
        if (anotarParaPrueba("ERROR", texto)) {
            return;
        }
        Alert a = new Alert(Alert.AlertType.ERROR, texto, ButtonType.OK);
        preparar(a, n, "Algo salió mal");
        a.setHeaderText(null);
        a.showAndWait();
    }

    static boolean pregunta(Node n, String texto, String titulo) {
        if (anotarParaPrueba("PREGUNTA", texto)) {
            return true;
        }
        ButtonType si = new ButtonType("Sí", ButtonBar.ButtonData.YES);
        ButtonType no = new ButtonType("No", ButtonBar.ButtonData.NO);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, texto, si, no);
        preparar(a, n, titulo == null ? "Pregunta" : titulo);
        a.setHeaderText(null);
        return a.showAndWait().filter(b -> b == si).isPresent();
    }

    /** Sí / No / Cancelar: devuelve true, false o null. */
    static Boolean preguntaConCancelar(Node n, String texto, String titulo) {
        if (anotarParaPrueba("PREGUNTA", texto)) {
            return true;
        }
        ButtonType si = new ButtonType("Sí", ButtonBar.ButtonData.YES);
        ButtonType no = new ButtonType("No", ButtonBar.ButtonData.NO);
        ButtonType cancelar = new ButtonType("Cancelar", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, texto, si, no, cancelar);
        preparar(a, n, titulo);
        a.setHeaderText(null);
        Optional<ButtonType> r = a.showAndWait();
        if (r.isEmpty() || r.get() == cancelar) {
            return null;
        }
        return r.get() == si;
    }

    /** Dos botones con nombre propio: devuelve 0 (primero), 1 (segundo) o -1 (cancelar). */
    static int elegir(Node n, String titulo, String texto, String opcion1, String opcion2) {
        if (anotarParaPrueba("ELEGIR", texto)) {
            return 0;
        }
        ButtonType b1 = new ButtonType(opcion1, ButtonBar.ButtonData.YES);
        ButtonType b2 = new ButtonType(opcion2, ButtonBar.ButtonData.NO);
        ButtonType cancelar = new ButtonType("Cancelar", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, texto, b1, b2, cancelar);
        preparar(a, n, titulo);
        a.setHeaderText(titulo);
        Optional<ButtonType> r = a.showAndWait();
        if (r.isEmpty() || r.get() == cancelar) {
            return -1;
        }
        return r.get() == b1 ? 0 : 1;
    }

    /** Tres botones con nombre propio: devuelve 0, 1, 2 o -1 (cancelar). "predeterminado" queda resaltado y es el
     * que se activa con Enter (Mejora 4: de fábrica siempre "Solo ZIP", que es la opción 0). */
    static int elegir3(Node n, String titulo, String texto, String opcion1, String opcion2, String opcion3,
            int predeterminado) {
        ButtonType b1 = new ButtonType(opcion1, ButtonBar.ButtonData.OTHER);
        ButtonType b2 = new ButtonType(opcion2, ButtonBar.ButtonData.OTHER);
        ButtonType b3 = new ButtonType(opcion3, ButtonBar.ButtonData.OTHER);
        ButtonType cancelar = new ButtonType("Cancelar", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, texto, b1, b2, b3, cancelar);
        preparar(a, n, titulo);
        a.setHeaderText(titulo);
        ButtonType[] botones = { b1, b2, b3 };
        if (predeterminado >= 0 && predeterminado < botones.length) {
            Object boton = a.getDialogPane().lookupButton(botones[predeterminado]);
            if (boton instanceof Button bb) {
                bb.setDefaultButton(true);
            }
        }
        Optional<ButtonType> r = a.showAndWait();
        if (r.isEmpty() || r.get() == cancelar) {
            return -1;
        }
        return r.get() == b1 ? 0 : r.get() == b2 ? 1 : 2;
    }

    static String pedirTexto(Node n, String texto, String titulo, String inicial) {
        TextInputDialog d = new TextInputDialog(inicial == null ? "" : inicial);
        preparar(d, n, titulo);
        d.setHeaderText(null);
        d.setContentText(texto);
        return d.showAndWait().map(String::trim).filter(s -> !s.isEmpty()).orElse(null);
    }

    /** La contraseña de un comprimido (RAR, 7z, ZIP...). null = no la sabe. */
    static String pedirClaveComprimido(Node n, String archivo, boolean incorrecta) {
        Dialog<String> d = new Dialog<>();
        preparar(d, n, "Contraseña");
        d.setHeaderText("Este archivo comprimido tiene contraseña:\n" + archivo);
        PasswordField campo = new PasswordField();
        campo.setPromptText("Escriba la contraseña");
        VBox caja = new VBox(8);
        if (incorrecta) {
            Label mal = new Label("La contraseña no es correcta. Pruebe otra vez.");
            mal.setStyle("-fx-text-fill: #d32f2f; -fx-font-weight: bold;");
            caja.getChildren().add(mal);
        }
        Label nota = new Label("Si no la sabe, toque Cancelar: el archivo se copia tal cual, sin abrirlo.");
        nota.setWrapText(true);
        caja.getChildren().addAll(new Label("Contraseña:"), campo, nota);
        caja.setPadding(new Insets(10));
        d.getDialogPane().setContent(caja);
        ButtonType ok = new ButtonType("Aceptar", ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        d.setResultConverter(b -> b == ok ? campo.getText() : null);
        Platform.runLater(campo::requestFocus);
        return d.showAndWait().filter(t -> !t.isEmpty()).orElse(null);
    }

    /** Hace algo en la pantalla y espera la respuesta (para preguntar desde un trabajo en segundo plano). */
    static <T> T enFx(java.util.function.Supplier<T> que) {
        if (Platform.isFxApplicationThread()) {
            return que.get();
        }
        java.util.concurrent.FutureTask<T> t = new java.util.concurrent.FutureTask<>(que::get);
        Platform.runLater(t);
        try {
            return t.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.util.concurrent.ExecutionException e) {
            return null;
        }
    }

    static String pedirClave(Node n, String archivo, String nota) {
        Dialog<String> d = new Dialog<>();
        preparar(d, n, "Contraseña");
        d.setHeaderText("Este PDF tiene contraseña:\n" + archivo);
        PasswordField campo = new PasswordField();
        campo.setPromptText("Escriba la contraseña");
        VBox caja = new VBox(8, new Label("Contraseña:"), campo);
        if (nota != null) {
            Label l = new Label(nota);
            l.setWrapText(true);
            caja.getChildren().add(l);
        }
        caja.setPadding(new Insets(10));
        d.getDialogPane().setContent(caja);
        ButtonType ok = new ButtonType("Aceptar", ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        d.setResultConverter(b -> b == ok ? campo.getText() : null);
        Platform.runLater(campo::requestFocus);
        return d.showAndWait().filter(s -> !s.isEmpty()).orElse(null);
    }

    // ------------------------------------------------------------ archivos
    private static File inicio(File sugerido) {
        if (sugerido != null && sugerido.isDirectory()) {
            return sugerido;
        }
        if (ultimaCarpeta != null && ultimaCarpeta.isDirectory()) {
            return ultimaCarpeta;
        }
        return new File(System.getProperty("user.home"));
    }

    static List<File> elegirPdfs(Node n, boolean varios) {
        FileChooser fc = new FileChooser();
        fc.setTitle(varios ? "Elegir PDF" : "Elegir el PDF");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF", "*.pdf", "*.PDF"));
        fc.setInitialDirectory(inicio(null));
        List<File> r;
        if (varios) {
            r = fc.showOpenMultipleDialog(ventana(n));
        } else {
            File f = fc.showOpenDialog(ventana(n));
            r = f == null ? null : List.of(f);
        }
        if (r != null && !r.isEmpty()) {
            ultimaCarpeta = r.get(0).getParentFile();
        }
        return r;
    }

    static File elegirComprimido(Node n) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Elegir archivo comprimido (ZIP, RAR, 7z...)");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Comprimidos (ZIP, RAR, 7z, TAR, GZ...)",
                Comprimidos.patrones()));
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Todos los archivos", "*.*"));
        fc.setInitialDirectory(inicio(null));
        File f = fc.showOpenDialog(ventana(n));
        if (f != null) {
            ultimaCarpeta = f.getParentFile();
        }
        return f;
    }

    static File elegirCarpeta(Node n, String titulo, File desde) {
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle(titulo);
        dc.setInitialDirectory(inicio(desde));
        File f = dc.showDialog(ventana(n));
        if (f != null) {
            ultimaCarpeta = f;
        }
        return f;
    }

    static File guardarComo(Node n, File sugerido, String tipo, String extension, String titulo) {
        FileChooser fc = new FileChooser();
        fc.setTitle(titulo);
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(tipo, "*" + extension));
        fc.setInitialDirectory(inicio(sugerido.getParentFile()));
        fc.setInitialFileName(sugerido.getName());
        File f = fc.showSaveDialog(ventana(n));
        if (f != null && !f.getName().toLowerCase().endsWith(extension)) {
            f = new File(f.getParentFile(), f.getName() + extension);
        }
        if (f != null) {
            ultimaCarpeta = f.getParentFile();
        }
        return f;
    }

    /** "C:/x/acta.pdf" + "foliado" -> "C:/x/acta_foliado.pdf" */
    static File sugerir(File original, String sufijo) {
        return new File(original.getParentFile(), Motor.sinExtension(original.getName()) + "_" + sufijo + ".pdf");
    }

    static void abrirCarpetaDe(File f) {
        try {
            if (System.getProperty("os.name").toLowerCase().contains("win")) {
                if (f.isFile()) {
                    new ProcessBuilder("explorer.exe", "/select,", f.getAbsolutePath()).start();
                } else {
                    new ProcessBuilder("explorer.exe", f.getAbsolutePath()).start();
                }
            } else if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().open(f.isFile() ? f.getParentFile() : f);
            }
        } catch (IOException | RuntimeException e) {
            // no se pudo abrir: no es grave
        }
    }

    static void abrirArchivo(File f) {
        try {
            if (System.getProperty("os.name").toLowerCase().contains("win")) {
                new ProcessBuilder("cmd", "/c", "start", "\"\"", "\"" + f.getAbsolutePath() + "\"").start();
            } else if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().open(f);
            }
        } catch (IOException | RuntimeException e) {
            // no se pudo abrir: no es grave
        }
    }

    /** Al terminar: lo que pasó y botones para abrir el resultado. */
    static void terminado(Node n, File resultado, String titulo, String detalleOriginal) {
        String tardo = tardoUltimo();
        String detalle = tardo == null ? detalleOriginal
                : (detalleOriginal == null || detalleOriginal.isBlank() ? tardo : detalleOriginal + "\n" + tardo);
        if (anotarParaPrueba("TERMINADO", titulo + " → " + (resultado == null ? "" : resultado.getName()) + " · "
                + detalle)) {
            return;
        }
        Stage s = new Stage();
        s.initModality(Modality.WINDOW_MODAL);
        Window w = ventana(n);
        if (w != null) {
            s.initOwner(w);
        }
        s.setTitle(titulo);
        Label t = new Label(titulo);
        t.setStyle("-fx-font-size: 1.3em; -fx-font-weight: bold;");
        Label d = new Label((detalle == null ? "" : detalle + "\n\n") + "Guardado en:\n" + resultado.getAbsolutePath());
        d.setWrapText(true);
        Button carpeta = boton("Abrir la carpeta", () -> abrirCarpetaDe(resultado));
        Button abrir = boton(resultado.isFile() && resultado.getName().toLowerCase().endsWith(".pdf") ?
                "Abrir el PDF" : "Abrir", () -> {
            if (resultado.isFile()) {
                abrirArchivo(resultado);
            } else {
                abrirCarpetaDe(resultado);
            }
        });
        Button cerrar = boton("Cerrar", s::close);
        cerrar.setDefaultButton(true);
        HBox botones = new HBox(8, abrir, carpeta, cerrar);
        botones.setAlignment(Pos.CENTER_RIGHT);
        VBox caja = new VBox(12, t, d, botones);
        caja.setPadding(new Insets(20));
        caja.setPrefWidth(520);
        caja.getStyleClass().addAll(Style.CONTAINER.css());
        Scene sc = new Scene(caja);
        if (w != null && w.getScene() != null) {
            sc.getStylesheets().addAll(w.getScene().getStylesheets());
        }
        Ui.estiloDialogo(sc.getRoot());
        s.setScene(sc);
        s.showAndWait();
    }

    /** Botón con un ícono de los mismos que usa PDFsam. */
    static Button boton(String texto, org.kordamp.ikonli.Ikon icono, Runnable accion) {
        Button b = boton(texto, accion);
        org.kordamp.ikonli.javafx.FontIcon i = new org.kordamp.ikonli.javafx.FontIcon(icono);
        i.getStyleClass().add("foliado-icono");
        b.setGraphic(i);
        return b;
    }

    /** Los colores de estas herramientas (se leen bien con el tema claro y con el oscuro). */
    /** Botones que se leen bien en tema claro y oscuro (avisos, preguntas y ventanitas). */
    static void estiloDialogo(javafx.scene.Parent p) {
        var css = Ui.class.getResource("/org/pdfsam/tools/foliado/dialogos.css");
        if (css != null && !p.getStylesheets().contains(css.toExternalForm())) {
            p.getStylesheets().add(css.toExternalForm());
        }
        if (!p.getStyleClass().contains("foliado-dialogo")) {
            p.getStyleClass().add("foliado-dialogo");
        }
    }

    static void estilo(javafx.scene.Parent p) {
        var css = Ui.class.getResource("/org/pdfsam/tools/foliado/foliado.css");
        if (css != null && !p.getStylesheets().contains(css.toExternalForm())) {
            p.getStylesheets().add(css.toExternalForm());
        }
    }

    /**
     * Botón de "elegir uno" (ToggleButton) que se lee bien en tema claro y oscuro: toma el aspecto de los botones
     * del tema y, cuando está elegido, se pinta azul con letra blanca.
     */
    static void interruptor(javafx.scene.control.ToggleButton t) {
        t.getStyleClass().add("button");
        Runnable pintar = () -> t.setStyle(t.isSelected()
                ? "-fx-background-color: #4a7fc1; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 4;"
                // gris medio transparente: sobre fondo claro queda clarito y sobre fondo oscuro queda oscuro
                : "-fx-background-color: rgba(128,128,128,0.25); -fx-background-radius: 4;");
        t.selectedProperty().addListener((o, a, b) -> pintar.run());
        pintar.run();
    }

    static Button boton(String texto, Runnable accion) {
        Button b = new Button(texto);
        b.getStyleClass().addAll(Style.BUTTON.css());
        b.setOnAction(e -> accion.run());
        return b;
    }

    // ------------------------------------------------------------ trabajo en segundo plano
    /** Lo que avisa el trabajo mientras avanza. */
    interface Progreso {
        void poner(double fraccion, String texto);

        boolean cancelado();
    }

    @FunctionalInterface
    interface Trabajo<T> {
        T hacer(Progreso p) throws Exception;
    }

    /**
     * Hace el trabajo sin congelar la ventana, con una barra de avance y (si se puede) el botón Cancelar. Al terminar
     * llama a listo (o a fallo) en la ventana.
     */
    static <T> void enSegundoPlano(Node n, String titulo, boolean conCancelar, Trabajo<T> trabajo, Consumer<T> listo,
            Consumer<Exception> fallo) {
        Stage s = new Stage();
        s.initModality(Modality.WINDOW_MODAL);
        Window w = ventana(n);
        if (w != null) {
            s.initOwner(w);
        }
        s.setTitle(titulo);
        Label t = new Label(titulo + "…");
        t.setStyle("-fx-font-weight: bold;");
        Label detalle = new Label("");
        detalle.setWrapText(true);
        ProgressBar barra = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
        barra.setMaxWidth(Double.MAX_VALUE);
        Label porcentaje = new Label("");
        Label tiempo = new Label("");
        tiempo.setWrapText(true);
        HBox fila = new HBox(8, barra, porcentaje);
        HBox.setHgrow(barra, Priority.ALWAYS);
        fila.setAlignment(Pos.CENTER_LEFT);
        AtomicBoolean cancelar = new AtomicBoolean(false);
        Button bc = boton("Cancelar", () -> cancelar.set(true));
        bc.setVisible(conCancelar);
        bc.setManaged(conCancelar);
        HBox botones = new HBox(bc);
        botones.setAlignment(Pos.CENTER_RIGHT);
        VBox caja = new VBox(10, t, fila, detalle, tiempo, botones);
        caja.setPadding(new Insets(20));
        caja.setPrefWidth(480);
        caja.getStyleClass().addAll(Style.CONTAINER.css());
        Scene sc = new Scene(caja);
        if (w != null && w.getScene() != null) {
            sc.getStylesheets().addAll(w.getScene().getStylesheets());
        }
        Ui.estiloDialogo(sc.getRoot());
        s.setScene(sc);
        s.setOnCloseRequest(e -> {
            e.consume();
            cancelar.set(true);
        });
        final long inicio = System.currentTimeMillis();
        final double[] estado = { -1, 0, System.currentTimeMillis() }; // última fracción y último cálculo de "faltan" (suavizado)
        Runnable ponerTiempo = () -> {
            long llevaMs = System.currentTimeMillis() - inicio;
            String txt = llevaMs < 1500 ? "" : "Lleva " + duracion(llevaMs);
            double f = estado[0];
            if (f >= 0.03 && f < 1 && llevaMs >= 3000) {
                double faltan = llevaMs * (1 - f) / f;
                // se suaviza para que no salte de un lado a otro; se va corrigiendo con cada avance
                estado[1] = estado[1] <= 0 ? faltan : estado[1] * 0.7 + faltan * 0.3;
                txt += " · Faltan unos " + duracion(Math.round(estado[1] / 5000.0) * 5000L);
            }
            if (System.currentTimeMillis() - (long) estado[2] > 8000) {
                txt += "\nSigue trabajando en este paso (no se puede medir en %). No está pegado: espere.";
            }
            tiempo.setText(txt);
        };
        javafx.animation.Timeline reloj = new javafx.animation.Timeline(
                new javafx.animation.KeyFrame(javafx.util.Duration.seconds(1), e -> ponerTiempo.run()));
        reloj.setCycleCount(javafx.animation.Animation.INDEFINITE);
        reloj.play();
        Progreso p = new Progreso() {
            private long ultimo;

            @Override
            public void poner(double fraccion, String texto) {
                long ahora = System.currentTimeMillis();
                estado[2] = ahora;
                if (ahora - ultimo < 80 && fraccion < 1) {
                    return;
                }
                ultimo = ahora;
                Platform.runLater(() -> {
                    if (fraccion < 0) {
                        barra.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
                        porcentaje.setText("");
                    } else {
                        barra.setProgress(Math.min(1, fraccion));
                        porcentaje.setText(Math.round(Math.min(1, fraccion) * 100) + " %");
                        estado[0] = fraccion;
                        ponerTiempo.run();
                    }
                    if (texto != null) {
                        detalle.setText(texto);
                    }
                });
            }

            @Override
            public boolean cancelado() {
                return cancelar.get();
            }
        };
        Thread hilo = new Thread(() -> {
            try {
                T r = trabajo.hacer(p);
                Platform.runLater(() -> {
                    reloj.stop();
                    duracionUltima = System.currentTimeMillis() - inicio;
                    finDuracion = System.currentTimeMillis();
                    cerrarSinFallar(s);
                    if (listo != null) {
                        listo.accept(r);
                    }
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    reloj.stop();
                    cerrarSinFallar(s);
                    if (fallo != null) {
                        fallo.accept(e);
                    } else {
                        error(n, textoError(e));
                    }
                });
            }
        }, "foliado-trabajo");
        hilo.setDaemon(true);
        hilo.start();
        s.show();
    }

    /**
     * Abre un PDF mostrando la ventanita de avance (con el tiempo que lleva) si es grande, sin congelar la ventana.
     * Espera el resultado como una llamada normal. Abrir un PDF no da un % real, así que se muestra el peso y el tiempo.
     */
    static Motor.Previa abrirPrevia(Node n, File pdf, String clave) throws IOException {
        if (!Platform.isFxApplicationThread() || sinVentanasParaPrueba || pdf.length() < 6L * 1024 * 1024) {
            return new Motor.Previa(pdf, clave);
        }
        Object[] res = new Object[2];
        Object llave = new Object();
        enSegundoPlano(n, "Abriendo el PDF", false, p -> {
            p.poner(-1, pdf.getName() + " (" + Dividir.textoPeso(pdf.length()) + ")\nLeyendo las hojas… en un PDF "
                    + "grande puede tardar; este paso no se puede medir en %.");
            return new Motor.Previa(pdf, clave);
        }, r -> {
            res[0] = r;
            Platform.exitNestedEventLoop(llave, null);
        }, e -> {
            res[1] = e;
            Platform.exitNestedEventLoop(llave, null);
        });
        Platform.enterNestedEventLoop(llave);
        if (res[1] instanceof IOException io) {
            throw io;
        }
        if (res[1] instanceof Exception ex) {
            throw new IOException(textoError(ex), ex);
        }
        return (Motor.Previa) res[0];
    }

    private static long duracionUltima, finDuracion;

    /** 2 min 10 s, 45 s, 1 h 5 min. */
    static String duracion(long ms) {
        long seg = Math.max(0, Math.round(ms / 1000.0));
        if (seg < 60) {
            return seg + " s";
        }
        long min = seg / 60;
        if (min < 60) {
            return min + " min" + (seg % 60 == 0 ? "" : " " + (seg % 60) + " s");
        }
        return (min / 60) + " h" + (min % 60 == 0 ? "" : " " + (min % 60) + " min");
    }

    /** Cuánto tardó el último trabajo, si terminó hace poco (para el aviso final); lo gasta al leerlo. */
    private static String tardoUltimo() {
        if (duracionUltima > 0 && System.currentTimeMillis() - finDuracion < 120_000) {
            String t = "Tardó " + duracion(duracionUltima) + ".";
            duracionUltima = 0;
            return t;
        }
        return null;
    }

    /** Cierra la ventanita de progreso sin que un error al cerrarla se trague el aviso de "terminó"/"falló"
     * que viene justo después (p. ej. si la ventana ya no es válida en ese momento). */
    private static void cerrarSinFallar(Stage s) {
        try {
            s.close();
        } catch (Exception e) {
            // no debe impedir que se avise que el trabajo terminó o falló
        }
    }

    static String textoError(Throwable e) {
        if (e instanceof Motor.ErrorProtegido) {
            return e.getMessage();
        }
        if (e instanceof Motor.ErrorDanado) {
            return e.getMessage();
        }
        String m = e.getMessage();
        if (m == null || m.isBlank()) {
            m = e.getClass().getSimpleName();
        }
        if (e instanceof java.nio.file.AccessDeniedException || m.toLowerCase().contains("being used by another")
                || m.toLowerCase().contains("access is denied")) {
            return "No se pudo guardar: el archivo está abierto en otro programa (o OneDrive lo está usando) o no hay "
                    + "permiso en esa carpeta. Espere unos segundos y pruebe otra vez, o guarde en otra carpeta.\n\n" + m;
        }
        if (e instanceof java.nio.file.FileSystemException f && !(e.getCause() instanceof IOException)
                && m.equals(f.getFile())) {
            // Windows solo dio la ruta: se explica qué pasó
            return "No se pudo usar esta carpeta o archivo:\n" + m + "\n\n" + textoCorto(e)
                    + "\n\nSi está en OneDrive, espere unos segundos y pruebe otra vez, o guarde en otra carpeta.";
        }
        return m;
    }

    /** Qué pasó, en pocas palabras (sin la ruta completa). */
    static String textoCorto(Throwable e) {
        if (e == null) {
            return "";
        }
        if (e instanceof java.nio.file.NoSuchFileException) {
            return "No se encontró.";
        }
        if (e instanceof java.nio.file.FileAlreadyExistsException) {
            return "Ya existe algo con ese nombre.";
        }
        if (e instanceof java.nio.file.DirectoryNotEmptyException) {
            return "La carpeta no está vacía.";
        }
        if (e instanceof java.nio.file.AccessDeniedException) {
            return "Windows no dio permiso (puede estar abierto u ocupado por OneDrive).";
        }
        if (e instanceof java.nio.file.FileSystemException f && f.getReason() != null) {
            return f.getReason();
        }
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }

    // ------------------------------------------------------------ imágenes
    static WritableImage imagenFx(BufferedImage b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = b.getRGB(0, 0, w, h, null, 0, w);
        WritableImage img = new WritableImage(w, h);
        img.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), px, 0, w);
        return img;
    }

    static String colorWeb(java.awt.Color c) {
        return Motor.hexDeColor(c);
    }

    static javafx.scene.paint.Color fx(java.awt.Color c) {
        return javafx.scene.paint.Color.rgb(c.getRed(), c.getGreen(), c.getBlue());
    }

    static java.awt.Color awt(javafx.scene.paint.Color c) {
        return new java.awt.Color((float) c.getRed(), (float) c.getGreen(), (float) c.getBlue());
    }

    static TextField campo(String valor) {
        TextField t = new TextField(valor == null ? "" : valor);
        t.setMaxWidth(Double.MAX_VALUE);
        return t;
    }
}
