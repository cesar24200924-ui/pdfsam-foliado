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
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * "Imagen a PDF" (juntar fotos o imágenes en un PDF, ordenarlas arrastrando y girarlas) y "Escanear fotos" (fotos
 * del celular a un PDF que parece escaneado: recorta el papel solo y lo deja en gris o en blanco y negro; las
 * miniaturas muestran cómo quedará).
 */
class ImagenesPanel extends BorderPane {
    static final List<String> EXT_IMAGEN = List.of(".jpg", ".jpeg", ".png", ".bmp", ".tif", ".tiff", ".gif", ".webp");

    private static final ExecutorService HILO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "imagenes-miniaturas");
        t.setDaemon(true);
        return t;
    });

    private static final class Item {
        final File src;
        int rot;

        Item(File src, int rot) {
            this.src = src;
            this.rot = rot;
        }

        Item copia() {
            return new Item(src, rot);
        }
    }

    private final boolean escanear;
    private final List<Item> items = new ArrayList<>();
    private final Deque<List<Item>> deshacer = new ArrayDeque<>();
    private final Map<String, Image> miniaturas = new HashMap<>();
    private final AtomicLong version = new AtomicLong();
    private final FlowPane cuadricula = new FlowPane(10, 12);
    private final VBox zona;
    private final Button btnCrear;
    private final Label lblInfo = new Label("");
    private final ToggleGroup tamano = new ToggleGroup(), modo = new ToggleGroup();
    private final CheckBox margen = new CheckBox("Dejar margen blanco");
    private final CheckBox recorte = new CheckBox("Recortar el papel automáticamente");
    private int origenArrastre = -1;

    ImagenesPanel(boolean escanear) {
        this.escanear = escanear;
        Ui.estilo(this);
        Button agregar = Ui.boton("Agregar imágenes", UniconsLine.IMAGE_PLUS, this::elegir);
        agregar.setMaxWidth(Double.MAX_VALUE);
        agregar.setTooltip(HerramientaSimple.ayuda("Elija las fotos o imágenes (JPG, PNG, BMP, TIF, GIF, WEBP). Con "
                + "Ctrl o Shift marca varias. También puede arrastrarlas, o arrastrar una carpeta con fotos."));
        VBox op = new VBox(5);
        if (escanear) {
            Label n = Controles.nota("Fotos del celular a PDF: recorta el papel y lo deja como escaneado.");
            n.setMinHeight(Region.USE_PREF_SIZE);
            op.getChildren().addAll(n, Controles.titulo("Aspecto"));
            radio(op, modo, "bn", "Blanco y negro (como fotocopia)", "El papel queda blanco y la letra negra, como "
                    + "una fotocopia. Lo más liviano y lo que mejor se lee en documentos de texto.");
            radio(op, modo, "gris", "Escala de grises", "Sin colores, pero con grises (sirve si hay sellos o firmas "
                    + "suaves). Se mejora el contraste para que se lea mejor.");
            radio(op, modo, "color", "A color", "Respeta los colores de la foto (sellos de color, logos).");
            seleccionar(modo, "gris");
            recorte.setSelected(true);
            recorte.setTooltip(HerramientaSimple.ayuda("Busca el papel dentro de la foto (la parte clara distinta del "
                    + "fondo, como la mesa) y corta lo que sobra. Si no encuentra un papel claro, deja la foto "
                    + "entera."));
            op.getChildren().add(recorte);
            op.getChildren().add(Controles.titulo("Tamaño de la hoja"));
            radio(op, tamano, "carta", "Carta", "Cada foto en una hoja tamaño carta.");
            radio(op, tamano, "oficio", "Oficio (legal)", "Cada foto en una hoja tamaño oficio.");
            radio(op, tamano, "a4", "A4", "Cada foto en una hoja A4.");
            radio(op, tamano, "original", "Igual a la foto", "La hoja del tamaño de la foto.");
            seleccionar(tamano, "carta");
            Label c = Controles.nota("Las miniaturas muestran cómo quedará.");
            c.getStyleClass().add("foliado-acento");
            op.getChildren().add(c);
            modo.selectedToggleProperty().addListener((o, a, b) -> refrescarMiniaturas());
            recorte.selectedProperty().addListener((o, a, b) -> refrescarMiniaturas());
        } else {
            op.getChildren().add(Controles.titulo("Tamaño de la hoja"));
            radio(op, tamano, "original", "Igual a la imagen", "La hoja tiene el tamaño de la imagen.");
            radio(op, tamano, "carta", "Carta", "Cada imagen centrada en una hoja carta (vertical u horizontal según "
                    + "la imagen).");
            radio(op, tamano, "oficio", "Oficio (legal)", "Cada imagen centrada en una hoja oficio.");
            radio(op, tamano, "a4", "A4", "Cada imagen centrada en una hoja A4.");
            seleccionar(tamano, "carta");
            op.getChildren().add(Controles.titulo("Color"));
            radio(op, modo, "color", "A color", "Respeta los colores.");
            radio(op, modo, "gris", "Escala de grises", "Sin colores (con contraste mejorado).");
            radio(op, modo, "bn", "Blanco y negro", "Solo blanco y negro, como fotocopia.");
            seleccionar(modo, "color");
            margen.setSelected(true);
            margen.setTooltip(HerramientaSimple.ayuda("Deja un borde blanco alrededor de cada imagen en la hoja (no "
                    + "aplica con \"Igual a la imagen\")."));
            op.getChildren().add(margen);
        }
        Button deshacerB = Ui.boton("Deshacer", UniconsLine.REDO, this::deshacer);
        deshacerB.getGraphic().setScaleX(-1);
        deshacerB.setMaxWidth(Double.MAX_VALUE);
        deshacerB.setTooltip(HerramientaSimple.ayuda("Deshace el último cambio (agregar, girar, quitar o mover)."));
        Button limpiar = Ui.boton("Quitar todas", UniconsLine.TRASH_ALT, () -> {
            if (!items.isEmpty()) {
                antes();
                items.clear();
                actualizar();
            }
        });
        limpiar.setMaxWidth(Double.MAX_VALUE);
        limpiar.setTooltip(HerramientaSimple.ayuda("Quita todas las imágenes de la lista (los archivos no se borran)."));
        Label uso = Controles.nota("Arrastre las imágenes para ordenarlas: cada una será una hoja, en ese orden. Con "
                + "los botones de cada una la gira o la quita.");
        uso.setMinHeight(Region.USE_PREF_SIZE);
        VBox izqArriba = new VBox(8, agregar, op, deshacerB, limpiar, uso);
        izqArriba.setPadding(new Insets(10));
        ScrollPane s = new ScrollPane(izqArriba);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(s, Priority.ALWAYS);
        btnCrear = Ui.boton("Crear PDF", UniconsLine.FILE_EXPORT, this::crear);
        btnCrear.getStyleClass().addAll("footer-button", "run-button");
        btnCrear.setMaxWidth(Double.MAX_VALUE);
        btnCrear.setDisable(true);
        btnCrear.setTooltip(HerramientaSimple.ayuda("Arma el PDF con todas las imágenes, una por hoja, en el orden "
                + "en que las ve. Le pregunta dónde guardarlo."));
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this,
                escanear ? "extra-escanear" : "extra-imagenes"));
        manual.setMaxWidth(Double.MAX_VALUE);
        lblInfo.setWrapText(true);
        lblInfo.setStyle("-fx-font-weight: bold;");
        lblInfo.setMinHeight(Region.USE_PREF_SIZE);
        VBox abajo = new VBox(6, lblInfo, btnCrear, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(s, abajo);
        izq.setPrefWidth(330);
        izq.setMinWidth(280);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        cuadricula.setPadding(new Insets(12));
        ScrollPane sc = new ScrollPane(cuadricula);
        sc.setFitToWidth(true);
        Label z1 = new Label(escanear ? "Arrastre aquí las fotos del celular" : "Arrastre aquí sus fotos o imágenes");
        z1.setStyle("-fx-font-size: 1.25em; -fx-font-weight: bold;");
        Label z2 = new Label("JPG, PNG y más. Después las ordena arrastrándolas.");
        zona = new VBox(10, z1, z2, Ui.boton("Agregar imágenes", UniconsLine.IMAGE_PLUS, this::elegir));
        zona.setAlignment(Pos.CENTER);
        zona.setPadding(new Insets(30));
        zona.setMaxSize(520, 200);
        zona.getStyleClass().add("foliado-zona");
        StackPane centro = new StackPane(sc, zona);
        centro.setStyle("-fx-background-color: rgba(127,127,127,0.12);");
        setCenter(centro);
        BorderPane.setMargin(centro, new Insets(0, 0, 0, 4));
        for (Node n : List.of(centro, cuadricula, zona)) {
            n.setOnDragOver(e -> {
                if (e.getDragboard().hasFiles()) {
                    e.acceptTransferModes(TransferMode.COPY);
                    e.consume();
                }
            });
            n.setOnDragDropped(e -> {
                if (e.getDragboard().hasFiles()) {
                    List<File> f = List.copyOf(e.getDragboard().getFiles());
                    Platform.runLater(() -> recibir(f));
                    e.setDropCompleted(true);
                    e.consume();
                }
            });
        }
        actualizar();
    }

    private static void radio(VBox op, ToggleGroup g, String valor, String texto, String ayuda) {
        RadioButton r = new RadioButton(texto);
        r.setUserData(valor);
        r.setToggleGroup(g);
        r.setWrapText(true);
        r.setTooltip(HerramientaSimple.ayuda(ayuda));
        op.getChildren().add(r);
    }

    private static void seleccionar(ToggleGroup g, String v) {
        g.getToggles().stream().filter(t -> v.equals(t.getUserData())).findFirst().ifPresent(t -> t.setSelected(true));
    }

    private static String valor(ToggleGroup g, String normal) {
        return HerramientaSimple.valor(g, normal);
    }

    // ------------------------------------------------------------ imágenes
    private void elegir() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Elegir imágenes");
        List<String> p = new ArrayList<>();
        for (String e : EXT_IMAGEN) {
            p.add("*" + e);
            p.add("*" + e.toUpperCase(Locale.ROOT));
        }
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Imágenes", p));
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Todos los archivos", "*.*"));
        List<File> r = fc.showOpenMultipleDialog(Ui.ventana(this));
        if (r != null && !r.isEmpty()) {
            recibir(r);
        }
    }

    private static boolean esImagen(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return f.isFile() && EXT_IMAGEN.stream().anyMatch(n::endsWith);
    }

    void recibir(List<File> rutas) {
        List<File> nuevas = new ArrayList<>();
        for (File f : rutas) {
            if (f.isDirectory()) {
                File[] d = f.listFiles(ImagenesPanel::esImagen);
                if (d != null) {
                    java.util.Arrays.sort(d, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                    nuevas.addAll(List.of(d));
                }
            } else if (esImagen(f)) {
                nuevas.add(f);
            }
        }
        if (nuevas.isEmpty()) {
            Ui.aviso(this, "No se encontraron imágenes que se puedan abrir.");
            return;
        }
        antes();
        for (File f : nuevas) {
            items.add(new Item(f, 0));
        }
        actualizar();
    }

    private List<Item> estado() {
        List<Item> r = new ArrayList<>();
        items.forEach(i -> r.add(i.copia()));
        return r;
    }

    private void antes() {
        deshacer.push(estado());
        if (deshacer.size() > 100) {
            deshacer.removeLast();
        }
    }

    private void deshacer() {
        if (!deshacer.isEmpty()) {
            items.clear();
            items.addAll(deshacer.pop());
            actualizar();
        }
    }

    private void refrescarMiniaturas() {
        miniaturas.clear();
        version.incrementAndGet();
        actualizar();
    }

    private String clave(Item it) {
        return it.src.getAbsolutePath() + "|" + it.rot + "|" + (escanear ? valor(modo, "gris") + recorte.isSelected()
                : "");
    }

    private void actualizar() {
        boolean hay = !items.isEmpty();
        zona.setVisible(!hay);
        zona.setManaged(!hay);
        btnCrear.setDisable(!hay);
        lblInfo.setText(hay ? items.size() + (items.size() == 1 ? " imagen" : " imágenes") + " · cada una será una hoja" :
                "");
        List<Node> celdas = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            celdas.add(celda(i));
        }
        cuadricula.getChildren().setAll(celdas);
        pedirMiniaturas();
    }

    private Node celda(int pos) {
        Item it = items.get(pos);
        int lado = 160;
        ImageView iv = new ImageView();
        iv.setPreserveRatio(true);
        iv.setFitWidth(lado - 12);
        iv.setFitHeight(lado - 12);
        Image img = miniaturas.get(clave(it));
        if (img != null) {
            iv.setImage(img);
        }
        StackPane marco = new StackPane(iv);
        marco.setPrefSize(lado, lado);
        marco.setMinSize(lado, lado);
        marco.setStyle("-fx-background-color: white; -fx-border-color: rgba(0,0,0,0.2); -fx-border-radius: 4; "
                + "-fx-background-radius: 4;");
        if (img == null) {
            Label c = new Label("Cargando…");
            c.setOpacity(0.5);
            marco.getChildren().add(c);
        }
        HBox botones = new HBox(3, chico(UniconsLine.REDO, "Girar a la izquierda", true, () -> girar(pos, -90)),
                chico(UniconsLine.REDO, "Girar a la derecha", false, () -> girar(pos, 90)),
                chico(UniconsLine.TRASH_ALT, "Quitar", false, () -> {
                    antes();
                    items.remove(pos);
                    actualizar();
                }));
        botones.setAlignment(Pos.TOP_CENTER);
        botones.setPadding(new Insets(4));
        botones.setPickOnBounds(false);
        botones.setVisible(false);
        StackPane.setAlignment(botones, Pos.TOP_CENTER);
        marco.getChildren().add(botones);
        Label numero = new Label((pos + 1) + ". " + it.src.getName());
        numero.setMaxWidth(lado + 10);
        VBox celda = new VBox(4, marco, numero);
        celda.setAlignment(Pos.TOP_CENTER);
        celda.setOnMouseEntered(e -> botones.setVisible(true));
        celda.setOnMouseExited(e -> botones.setVisible(false));
        Tooltip.install(celda, new Tooltip("Hoja " + (pos + 1) + ": " + it.src.getName()
                + "\nArrástrela para cambiarla de lugar."));
        celda.setOnDragDetected(e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            origenArrastre = pos;
            Dragboard db = celda.startDragAndDrop(TransferMode.MOVE);
            ClipboardContent cc = new ClipboardContent();
            cc.putString("img:" + pos);
            db.setContent(cc);
            var foto = marco.snapshot(null, null);
            db.setDragView(foto, foto.getWidth() / 2, foto.getHeight() / 2);
            e.consume();
        });
        celda.setOnDragOver(e -> {
            if (origenArrastre >= 0 && e.getGestureSource() != celda) {
                e.acceptTransferModes(TransferMode.MOVE);
                boolean despues = e.getX() > celda.getWidth() / 2;
                celda.setStyle(despues ? "-fx-border-color: transparent #2b7de9 transparent transparent; "
                        + "-fx-border-width: 0 4 0 0;" : "-fx-border-color: transparent transparent transparent "
                        + "#2b7de9; -fx-border-width: 0 0 0 4;");
                e.consume();
            }
        });
        celda.setOnDragExited(e -> celda.setStyle(""));
        celda.setOnDragDropped(e -> {
            if (origenArrastre >= 0) {
                boolean despues = e.getX() > celda.getWidth() / 2;
                mover(origenArrastre, pos + (despues ? 1 : 0));
                origenArrastre = -1;
                e.setDropCompleted(true);
                e.consume();
            }
        });
        celda.setOnDragDone(e -> origenArrastre = -1);
        return celda;
    }

    private Button chico(Ikon icono, String ayuda, boolean alReves, Runnable accion) {
        Button b = Ui.boton("", icono, accion);
        if (alReves) {
            b.getGraphic().setScaleX(-1);
        }
        b.setTooltip(new Tooltip(ayuda));
        b.setStyle("-fx-background-color: " + (icono == UniconsLine.TRASH_ALT ? "#d32f2f" : "#1f6fd1")
                + "; -fx-background-radius: 4; -fx-padding: 4 6 4 6;");
        if (b.getGraphic() instanceof org.kordamp.ikonli.javafx.FontIcon fi) {
            fi.setIconColor(Color.WHITE);
            fi.setIconSize(16);
        }
        b.setFocusTraversable(false);
        return b;
    }

    private void girar(int pos, int g) {
        antes();
        Item it = items.get(pos);
        it.rot = ((it.rot + g) % 360 + 360) % 360;
        actualizar();
    }

    private void mover(int desde, int hasta) {
        if (desde == hasta || desde + 1 == hasta) {
            return;
        }
        antes();
        Item it = items.remove(desde);
        items.add(hasta > desde ? hasta - 1 : hasta, it);
        actualizar();
    }

    private void pedirMiniaturas() {
        long v = version.get();
        List<Item> faltan = new ArrayList<>();
        for (Item it : items) {
            if (!miniaturas.containsKey(clave(it))) {
                faltan.add(it.copia());
            }
        }
        if (faltan.isEmpty()) {
            return;
        }
        String m = escanear ? valor(modo, "gris") : "color";
        boolean rec = recorte.isSelected();
        HILO.submit(() -> {
            for (Item it : faltan) {
                if (version.get() != v) {
                    return;
                }
                String k = it.src.getAbsolutePath() + "|" + it.rot + "|" + (escanear ? m + rec : "");
                try {
                    Object r = MotorExtra.consultar("ayudas.miniatura_imagen", Json.mapa("ruta",
                            it.src.getAbsolutePath(), "rot", it.rot, "ancho", 240, "escanear", escanear, "modo", m,
                            "recorte", rec));
                    File png = new File(Json.texto(r));
                    Image img = new Image(png.toURI().toString());
                    Files.deleteIfExists(png.toPath());
                    Platform.runLater(() -> {
                        if (version.get() == v) {
                            miniaturas.put(k, img);
                            for (int i = 0; i < items.size() && i < cuadricula.getChildren().size(); i++) {
                                if (clave(items.get(i)).equals(k)) {
                                    VBox celda = (VBox) cuadricula.getChildren().get(i);
                                    StackPane marco = (StackPane) celda.getChildren().get(0);
                                    ((ImageView) marco.getChildren().get(0)).setImage(img);
                                    marco.getChildren().removeIf(x -> x instanceof Label l
                                            && "Cargando…".equals(l.getText()));
                                }
                            }
                        }
                    });
                } catch (Exception e) {
                    // sin miniatura: se ve "Cargando…" (se guarda igual)
                }
            }
        });
    }

    // ------------------------------------------------------------ crear
    private void crear() {
        if (items.isEmpty()) {
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        File primero = items.get(0).src;
        File salida = Ui.guardarComo(this, new File(primero.getAbsoluteFile().getParentFile(),
                Motor.sinExtension(primero.getName()) + ".pdf"), "PDF", ".pdf", "Guardar el PDF");
        if (salida == null) {
            return;
        }
        List<Object> lista = new ArrayList<>();
        for (Item it : items) {
            lista.add(Json.mapa("src", it.src.getAbsolutePath(), "rot", it.rot));
        }
        Map<String, Object> args = Json.mapa("items", lista, "salida", salida.getAbsolutePath(), "tamano",
                valor(tamano, "carta"), "margen", !escanear && margen.isSelected() ? 20 : 0, "modo",
                valor(modo, escanear ? "gris" : "color"), "escanear", escanear, "recorte", recorte.isSelected());
        int n = items.size();
        Ui.enSegundoPlano(this, escanear ? "Escaneando" : "Creando PDF", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar("ayudas.crear_pdf_imagenes", args, p);
                m.terminar();
            }
            return salida;
        }, r -> Ui.terminado(this, r, "PDF creado", n + (n == 1 ? " hoja." : " hojas.")), e -> {
            if (e instanceof Dividir.Cancelado) {
                Ui.aviso(this, "Se canceló. No se guardó nada.");
            } else {
                Ui.error(this, Ui.textoError(e));
            }
        });
    }

    // ------------------------------------------------------------ para las pruebas
    int cuantasParaPrueba() {
        return items.size();
    }

    void crearParaPrueba(File salida) throws Exception {
        List<Object> lista = new ArrayList<>();
        for (Item it : items) {
            lista.add(Json.mapa("src", it.src.getAbsolutePath(), "rot", it.rot));
        }
        try (MotorExtra m = MotorExtra.abrir()) {
            m.llamar("ayudas.crear_pdf_imagenes", Json.mapa("items", lista, "salida", salida.getAbsolutePath(),
                    "tamano", valor(tamano, "carta"), "margen", 0, "modo", valor(modo, "color"), "escanear", escanear,
                    "recorte", recorte.isSelected()), null);
            m.terminar();
        }
    }
}
