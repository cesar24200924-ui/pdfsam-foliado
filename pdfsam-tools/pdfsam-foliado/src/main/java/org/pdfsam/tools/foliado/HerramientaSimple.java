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
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;
import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;
import org.pdfsam.ui.components.support.Views;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pantalla común para las herramientas "de un paso" del motor extra (comprimir, proteger, quitar links, OCR,
 * convertir, reparar...), igual que en el programa de donde vienen: todas aceptan un archivo, varios, una carpeta con
 * subcarpetas o un comprimido. A la izquierda: 1. qué procesar, 2. opciones y el botón; a la derecha la vista previa.
 */
abstract class HerramientaSimple extends BorderPane {

    /** Cómo es la herramienta. */
    record Datos(String titulo, String descripcion, String sufijo, String extSalida, String textoBoton, Ikon icono,
                 String seccionManual) {
    }

    protected final Datos datos;
    /** Qué archivos acepta (de fábrica solo PDF). */
    protected List<String> extensiones = List.of(".pdf");
    /** El resultado de un archivo es una carpeta (no un archivo). */
    protected boolean salidaCarpeta;
    /** Revisar que el PDF resultado no crezca de más (si crece, se optimiza sin perder calidad). */
    protected boolean vigilar = true;
    protected String textoElegir = "Elegir PDF";

    // lo elegido
    protected final List<File> archivos = new ArrayList<>();
    protected File carpetaOComprimido;
    protected final Map<File, String> claves = new HashMap<>();

    protected final VBox opciones = new VBox(6);
    protected final VBox extraPrevia = new VBox(4);
    protected final Label lblOrigen = new Label("");
    protected final Button btn;
    protected final VistaPrevia vista;
    private final StackPane centro = new StackPane();
    private final ListView<String> lista = new ListView<>();
    private final Label carpetaPrevia = new Label();
    private final List<Button> botonesElegir = new ArrayList<>();

    HerramientaSimple(Datos d) {
        this.datos = d;
        Ui.estilo(this);
        Label desc = Controles.nota(d.descripcion());
        desc.setMinHeight(Region.USE_PREF_SIZE);

        // ---------- 1. qué procesar
        Button elegir = Ui.boton(textoElegir, UniconsLine.FILE_ALT, this::elegirArchivos);
        elegir.setMaxWidth(Double.MAX_VALUE);
        botonesElegir.add(elegir);
        elegir.setTooltip(ayuda("Elija uno o varios archivos (con Ctrl o Shift puede marcar varios a la vez). "
                + "Con uno solo, el resultado se guarda donde usted diga; con varios, se le pregunta una carpeta "
                + "y cada uno sale con su nombre."));
        Button carpeta = Ui.boton("Carpeta o comprimido", UniconsLine.FOLDER, () -> {
        });
        carpeta.setMaxWidth(Double.MAX_VALUE);
        carpeta.setTooltip(ayuda("Procesa TODOS los archivos de una carpeta (con sus subcarpetas) o de un "
                + "comprimido (ZIP, RAR, 7z...). Antes de empezar verá el árbol de carpetas y cuántos archivos hay. "
                + "El resultado queda con la misma estructura de carpetas."));
        ContextMenu menu = new ContextMenu();
        MenuItem mc = new MenuItem("Elegir carpeta");
        mc.setOnAction(e -> {
            File f = Ui.elegirCarpeta(this, "Elegir la carpeta (se incluyen todas las subcarpetas)", null);
            if (f != null) {
                recibir(List.of(f));
            }
        });
        MenuItem mz = new MenuItem("Elegir comprimido (ZIP, RAR, 7z...)");
        mz.setOnAction(e -> {
            File f = Ui.elegirComprimido(this);
            if (f != null) {
                recibir(List.of(f));
            }
        });
        menu.getItems().addAll(mc, mz);
        carpeta.setOnAction(e -> menu.show(carpeta, Side.BOTTOM, 0, 0));
        lblOrigen.setWrapText(true);
        lblOrigen.setStyle("-fx-font-weight: bold;");
        lblOrigen.setMinHeight(Region.USE_PREF_SIZE);
        VBox pOrigen = Controles.bloque(desc, elegir, carpeta, lblOrigen,
                Controles.nota("También puede arrastrar los archivos, una carpeta o un comprimido a la derecha."));

        VBox cajas = new VBox(Style.DEFAULT_SPACING);
        cajas.getChildren().addAll(Views.titledPane("1. ¿Qué quiere procesar?", pOrigen),
                Views.titledPane("2. Opciones", opciones));
        for (Node n : cajas.getChildren()) {
            ((TitledPane) n).setMaxWidth(Double.MAX_VALUE);
        }
        cajas.setPadding(new Insets(4, 8, 8, 4));
        ScrollPane scroll = new ScrollPane(cajas);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        btn = Ui.boton(d.textoBoton(), d.icono(), this::ejecutar);
        btn.getStyleClass().addAll("footer-button", "run-button");
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.setDisable(true);
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, d.seccionManual()));
        manual.setMaxWidth(Double.MAX_VALUE);
        manual.setTooltip(ayuda("Abre el manual en la parte de \"" + d.titulo() + "\", con el paso a paso y las "
                + "preguntas frecuentes."));
        VBox abajo = new VBox(6, btn, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(scroll, abajo);
        izq.setPrefWidth(440);
        izq.setMinWidth(340);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        // ---------- derecha
        Button elegir2 = Ui.boton(textoElegir, UniconsLine.FILE_ALT, this::elegirArchivos);
        botonesElegir.add(elegir2);
        vista = new VistaPrevia("Arrastre aquí lo que quiere procesar",
                "Un archivo, varios, una carpeta o un comprimido (ZIP, RAR, 7z...).", List.of(elegir2), this::recibir);
        vista.lblAyuda.setText("Vista previa (todavía no se guarda nada).");
        vista.alCambiarHoja(() -> {
            if (vista.hayPdf()) {
                vista.lblHoja.setText("Hoja " + (vista.indice() + 1) + " de " + vista.total());
            }
        });
        carpetaPrevia.setWrapText(true);
        carpetaPrevia.setStyle("-fx-font-size: 1.15em;");
        carpetaPrevia.setPadding(new Insets(30));
        carpetaPrevia.setAlignment(Pos.TOP_LEFT);
        lista.setPlaceholder(new Label(""));
        centro.getChildren().addAll(vista, lista, carpetaPrevia);
        StackPane.setAlignment(carpetaPrevia, Pos.TOP_LEFT);
        mostrar(vista);
        extraPrevia.setPadding(new Insets(6, 8, 8, 8));
        BorderPane der = new BorderPane(centro);
        der.setBottom(extraPrevia);
        setCenter(der);
        BorderPane.setMargin(der, new Insets(0, 0, 0, 4));
        for (Node n : List.of(lista, carpetaPrevia, der)) {
            n.setOnDragOver(e -> {
                if (e.getDragboard().hasFiles()) {
                    e.acceptTransferModes(TransferMode.COPY);
                }
                e.consume();
            });
            n.setOnDragDropped(e -> {
                boolean ok = e.getDragboard().hasFiles();
                if (ok) {
                    List<File> f = List.copyOf(e.getDragboard().getFiles());
                    Platform.runLater(() -> recibir(f));
                }
                e.setDropCompleted(ok);
                e.consume();
            });
        }
    }

    private void mostrar(Node n) {
        for (Node x : centro.getChildren()) {
            x.setVisible(x == n);
        }
    }

    /** Cambia el texto de los botones de elegir (por ejemplo "Elegir archivos" para Word/Excel). */
    protected void textoElegir(String texto) {
        textoElegir = texto;
        botonesElegir.forEach(b -> b.setText(texto));
    }

    // ------------------------------------------------------------ piezas para las opciones
    static Tooltip ayuda(String texto) {
        Tooltip t = new Tooltip(texto);
        t.setWrapText(true);
        t.setMaxWidth(420);
        t.setShowDuration(Duration.seconds(60));
        t.setShowDelay(Duration.millis(350));
        return t;
    }

    /** Opciones de "una de estas": {valor, texto, detalle (o null), ayuda}. */
    protected ToggleGroup radios(String... valorTextoDetalleAyuda) {
        ToggleGroup g = new ToggleGroup();
        for (int i = 0; i + 3 < valorTextoDetalleAyuda.length; i += 4) {
            RadioButton r = new RadioButton(valorTextoDetalleAyuda[i + 1]);
            r.setUserData(valorTextoDetalleAyuda[i]);
            r.setToggleGroup(g);
            String det = valorTextoDetalleAyuda[i + 2];
            String ay = valorTextoDetalleAyuda[i + 3];
            if (ay != null && !ay.isBlank()) {
                r.setTooltip(ayuda(ay));
            }
            r.setWrapText(true);
            opciones.getChildren().add(r);
            if (det != null && !det.isBlank()) {
                Label l = Controles.nota(det);
                l.setPadding(new Insets(0, 0, 2, 24));
                l.setMinHeight(Region.USE_PREF_SIZE);
                opciones.getChildren().add(l);
            }
            if (g.getSelectedToggle() == null) {
                r.setSelected(true);
            }
        }
        return g;
    }

    static String valor(ToggleGroup g, String normal) {
        return g.getSelectedToggle() == null ? normal : String.valueOf(g.getSelectedToggle().getUserData());
    }

    protected void elegirValor(ToggleGroup g, String valor) {
        g.getToggles().stream().filter(t -> valor.equals(t.getUserData())).findFirst().ifPresent(t -> t.setSelected(true));
    }

    protected CheckBox casilla(String texto, boolean marcada, String detalle, String ayuda) {
        CheckBox c = new CheckBox(texto);
        c.setSelected(marcada);
        c.setWrapText(true);
        if (ayuda != null) {
            c.setTooltip(ayuda(ayuda));
        }
        opciones.getChildren().add(c);
        if (detalle != null && !detalle.isBlank()) {
            Label l = Controles.nota(detalle);
            l.setPadding(new Insets(0, 0, 2, 24));
            l.setMinHeight(Region.USE_PREF_SIZE);
            opciones.getChildren().add(l);
        }
        return c;
    }

    protected TextField campo(String etiqueta, String ayuda, boolean oculto) {
        Label l = Controles.titulo(etiqueta);
        l.setMinHeight(Region.USE_PREF_SIZE);
        TextField t = oculto ? new PasswordField() : Ui.campo("");
        t.setMaxWidth(Double.MAX_VALUE);
        if (ayuda != null) {
            t.setTooltip(ayuda(ayuda));
        }
        opciones.getChildren().addAll(l, t);
        return t;
    }

    protected Label titulo(String texto) {
        Label l = Controles.titulo(texto);
        l.setMinHeight(Region.USE_PREF_SIZE);
        l.setPadding(new Insets(6, 0, 0, 0));
        opciones.getChildren().add(l);
        return l;
    }

    // ------------------------------------------------------------ para cada herramienta
    /** Revisa las opciones antes de empezar: el error en palabras, o null si está bien. */
    protected String validar() {
        return null;
    }

    /**
     * Hace el trabajo con UN archivo y devuelve lo que salió (para el resumen final). 'p' puede ser null (lotes).
     */
    protected abstract Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
            throws IOException;

    /** Lo que se dice al terminar (además de dónde quedó). */
    protected String detalleFinal(List<Object> resultados) {
        return "";
    }

    /** Algo más en la vista previa de un solo PDF (por ejemplo los links que tiene). */
    protected void extraPrevia(File pdf, String clave) {
    }

    /** Si al elegir un PDF con contraseña hay que pedirla (no en "Quitar contraseña", que la pide en sus opciones). */
    protected boolean pedirClaveAlElegir() {
        return true;
    }

    protected String sufijo() {
        return datos.sufijo();
    }

    protected String extSalida() {
        return datos.extSalida();
    }

    protected File nombreSalida(File entrada, File carpeta) {
        File c = carpeta != null ? carpeta : entrada.getAbsoluteFile().getParentFile();
        String base = Motor.sinExtension(entrada.getName()) + "_" + sufijo();
        return new File(c, salidaCarpeta ? base : base + extSalida());
    }

    // ------------------------------------------------------------ elegir
    private void elegirArchivos() {
        FileChooser fc = new FileChooser();
        fc.setTitle(textoElegir);
        List<String> patrones = new ArrayList<>();
        for (String e : extensiones) {
            patrones.add("*" + e);
            patrones.add("*" + e.toUpperCase(Locale.ROOT));
        }
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                extensiones.equals(List.of(".pdf")) ? "PDF" : "Archivos (" + String.join(", ", extensiones) + ")",
                patrones));
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Todos los archivos", "*.*"));
        List<File> r = fc.showOpenMultipleDialog(Ui.ventana(this));
        if (r != null && !r.isEmpty()) {
            recibir(r);
        }
    }

    protected boolean acepta(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return f.isFile() && extensiones.stream().anyMatch(n::endsWith);
    }

    void recibir(List<File> rutas) {
        if (rutas == null || rutas.isEmpty()) {
            return;
        }
        archivos.clear();
        carpetaOComprimido = null;
        extraPrevia.getChildren().clear();
        File primero = rutas.get(0);
        if (rutas.size() == 1 && (primero.isDirectory() || Comprimidos.es(primero.getName()))) {
            carpetaOComprimido = primero;
            lblOrigen.setText((primero.isDirectory() ? "Carpeta: " : "Comprimido: ") + primero.getName());
            carpetaPrevia.setText((primero.isDirectory() ? "📁  " : "🗜  ") + primero.getName()
                    + "\n\nAl procesar verá el árbol de carpetas y cuántos archivos hay.");
            vista.cerrar();
            mostrar(carpetaPrevia);
            btn.setDisable(false);
            return;
        }
        List<File> buenos = new ArrayList<>();
        for (File f : rutas) {
            if (acepta(f)) {
                buenos.add(f);
            }
        }
        if (buenos.isEmpty()) {
            Ui.aviso(this, "Eso no sirve para esta herramienta. Elija " + (extensiones.equals(List.of(".pdf")) ?
                    "archivos PDF" : "archivos " + String.join(", ", extensiones))
                    + ", una carpeta o un comprimido (ZIP, RAR, 7z...).");
            return;
        }
        if (buenos.size() == 1 && buenos.get(0).getName().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            File pdf = buenos.get(0);
            String c = null;
            if (pedirClaveAlElegir() && Motor.pideClave(pdf)) {
                c = Ui.pedirClave(this, pdf.getName(), null);
                if (c == null) {
                    return;
                }
                claves.put(pdf, c);
            }
            try {
                Motor.Previa p = Ui.abrirPrevia(this, pdf, c);
                vista.abrir(p);
                lblOrigen.setText(pdf.getName() + "  ·  " + p.hojas() + (p.hojas() == 1 ? " hoja" : " hojas")
                        + "  ·  " + Dividir.textoPeso(pdf.length()));
            } catch (Exception e) {
                // dañado o con contraseña: se puede procesar igual (por ejemplo Reparar o Quitar contraseña)
                vista.cerrar();
                lblOrigen.setText(pdf.getName() + "  ·  " + Dividir.textoPeso(pdf.length()));
                carpetaPrevia.setText("📄  " + pdf.getName() + "\n\n" + Ui.textoError(e));
                mostrar(carpetaPrevia);
                archivos.add(pdf);
                btn.setDisable(false);
                extraPrevia(pdf, c);
                return;
            }
            mostrar(vista);
            archivos.add(pdf);
            btn.setDisable(false);
            extraPrevia(pdf, c);
            return;
        }
        archivos.addAll(buenos);
        vista.cerrar();
        lista.getItems().setAll(buenos.stream().map(f -> "📄  " + f.getName()).toList());
        mostrar(buenos.size() == 1 ? carpetaPrevia : lista);
        if (buenos.size() == 1) {
            carpetaPrevia.setText("📄  " + buenos.get(0).getName() + "\n" + Dividir.textoPeso(buenos.get(0).length()));
        }
        lblOrigen.setText(buenos.size() == 1 ? buenos.get(0).getName() : buenos.size() + " archivos elegidos");
        btn.setDisable(false);
    }

    /** Pone algo en la parte de abajo de la vista previa (desde cualquier hilo). */
    protected void ponerExtra(Node... nodos) {
        Runnable r = () -> extraPrevia.getChildren().setAll(nodos);
        if (Platform.isFxApplicationThread()) {
            r.run();
        } else {
            Platform.runLater(r);
        }
    }

    // ------------------------------------------------------------ ejecutar
    void ejecutar() {
        if (archivos.isEmpty() && carpetaOComprimido == null) {
            return;
        }
        String msg = validar();
        if (msg != null) {
            Ui.aviso(this, msg);
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        if (carpetaOComprimido != null) {
            lote(carpetaOComprimido);
        } else if (archivos.size() == 1) {
            uno(archivos.get(0));
        } else {
            varios(new ArrayList<>(archivos));
        }
    }

    private void uno(File entrada) {
        File salida;
        if (salidaCarpeta) {
            File c = Ui.elegirCarpeta(this, "¿Dónde guardo el resultado?", entrada.getAbsoluteFile().getParentFile());
            if (c == null) {
                return;
            }
            salida = Lote.nombreLibre(nombreSalida(entrada, c).toPath()).toFile();
        } else {
            File sug = nombreSalida(entrada, null);
            String ext = extSalida();
            salida = Ui.guardarComo(this, sug, tipoDe(ext), ext, "Guardar el resultado");
            if (salida == null) {
                return;
            }
            if (salida.getAbsoluteFile().equals(entrada.getAbsoluteFile())) {
                Ui.aviso(this, "Elija otro nombre: así el archivo original no se reemplaza.");
                return;
            }
        }
        String clave = claves.get(entrada);
        File fin = salida;
        Ui.enSegundoPlano(this, datos.titulo(), true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                Object r = trabajar(m, entrada, fin, clave, p);
                vigilarTamano(m, entrada, fin, p);
                m.terminar();
                return List.of(r == null ? fin : r);
            }
        }, r -> listo(fin, r), this::fallo);
    }

    private void varios(List<File> entradas) {
        File carpeta = Ui.elegirCarpeta(this, "¿En qué carpeta guardo los resultados?",
                entradas.get(0).getAbsoluteFile().getParentFile());
        if (carpeta == null) {
            return;
        }
        Ui.enSegundoPlano(this, datos.titulo(), true, p -> {
            List<Object> resultados = new ArrayList<>();
            List<String> fallidos = new ArrayList<>();
            try (MotorExtra m = MotorExtra.abrir()) {
                for (int k = 0; k < entradas.size(); k++) {
                    if (p.cancelado()) {
                        throw new Dividir.Cancelado();
                    }
                    File e = entradas.get(k);
                    String texto = "Archivo " + (k + 1) + " de " + entradas.size() + ": " + e.getName();
                    p.poner((double) k / entradas.size(), texto);
                    int kk = k;
                    Ui.Progreso sub = new Ui.Progreso() {
                        @Override
                        public void poner(double f, String t) {
                            p.poner(f < 0 ? -1 : (kk + f) / entradas.size(), texto + (t == null ? "" : " · " + t));
                        }

                        @Override
                        public boolean cancelado() {
                            return p.cancelado();
                        }
                    };
                    File salida = Lote.nombreLibre(nombreSalida(e, carpeta).toPath()).toFile();
                    try {
                        Object r = trabajar(m, e, salida, claves.get(e), sub);
                        vigilarTamano(m, e, salida, sub);
                        resultados.add(r == null ? salida : r);
                    } catch (Dividir.Cancelado c) {
                        throw c;
                    } catch (IOException | RuntimeException ex) {
                        fallidos.add(e.getName() + ": " + Ui.textoError(ex));
                        if (!m.vivo()) {
                            throw ex;
                        }
                    }
                }
                m.terminar();
            }
            p.poner(1, "");
            if (!fallidos.isEmpty()) {
                resultados.add(new Fallidos(fallidos));
            }
            return resultados;
        }, r -> listo(carpeta, r), this::fallo);
    }

    /** Los que no se pudieron (para el resumen). */
    record Fallidos(List<String> lista) {
    }

    private void lote(File origen) {
        Lote.Operacion op = (entrada, salida, clave) -> {
            MotorExtra m = MotorExtra.compartido("lote");
            File s = salida;
            String base = Motor.sinExtension(salida.getName());
            if (salidaCarpeta) {
                s = new File(salida.getParentFile(), base);
                java.nio.file.Files.createDirectories(s.toPath());
            } else if (!extSalida().equalsIgnoreCase(".pdf")
                    || !salida.getName().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                s = new File(salida.getParentFile(), base + extSalida());
            }
            try {
                trabajar(m, entrada, s, clave, null);
            } catch (MotorExtra.ErrorMotor e) {
                if ("ErrorProtegido".equals(e.tipo)) {
                    throw new Motor.ErrorProtegido(e.getMessage());
                }
                if ("ErrorDanado".equals(e.tipo)) {
                    throw new Motor.ErrorDanado(e.getMessage(), e);
                }
                throw e;
            }
        };
        LoteUi.procesar(this, origen, op, sufijo(), datos.titulo(), null, extensiones);
    }

    /** Como en el programa original: si el PDF que salió pesa mucho más que el original, se optimiza sin perder
     * nada de calidad. */
    private void vigilarTamano(MotorExtra m, File entrada, File salida, Ui.Progreso p) {
        if (!vigilar || salidaCarpeta || !".pdf".equalsIgnoreCase(extSalida()) || !salida.isFile()) {
            return;
        }
        try {
            m.llamar("motor_pdf.vigilar_tamano", Json.mapa("salida", salida.getAbsolutePath(), "peso_original",
                    entrada.length()), p);
        } catch (IOException e) {
            // no es grave: el resultado ya está guardado
        }
    }

    private void listo(File donde, List<Object> resultados) {
        List<Object> buenos = new ArrayList<>();
        List<String> fallidos = new ArrayList<>();
        for (Object r : resultados) {
            if (r instanceof Fallidos f) {
                fallidos.addAll(f.lista());
            } else {
                buenos.add(r);
            }
        }
        String detalle = detalleFinal(buenos);
        if (!fallidos.isEmpty()) {
            detalle = (detalle.isEmpty() ? "" : detalle + "\n\n") + "No se pudieron procesar:\n"
                    + String.join("\n", fallidos.subList(0, Math.min(8, fallidos.size())));
        }
        Ui.terminado(this, donde, "Listo", detalle.isEmpty() ? null : detalle);
    }

    private void fallo(Exception e) {
        if (e instanceof Dividir.Cancelado) {
            Ui.aviso(this, "Se canceló. Lo que no terminó no se guardó.");
        } else {
            Ui.error(this, Ui.textoError(e));
        }
    }

    static String tipoDe(String ext) {
        return switch (ext.toLowerCase(Locale.ROOT)) {
            case ".docx" -> "Word";
            case ".xlsx" -> "Excel";
            case ".zip" -> "ZIP";
            case ".txt" -> "Texto";
            case ".mp3" -> "MP3";
            default -> "PDF";
        };
    }

    // ------------------------------------------------------------ para las pruebas
    /** Solo para pruebas: hace el trabajo con un archivo, sin ventanas. */
    Object trabajarParaPrueba(File entrada, File salida, String clave) throws IOException {
        try (MotorExtra m = MotorExtra.abrir()) {
            Object r = trabajar(m, entrada, salida, clave, null);
            m.terminar();
            return r;
        }
    }
}
