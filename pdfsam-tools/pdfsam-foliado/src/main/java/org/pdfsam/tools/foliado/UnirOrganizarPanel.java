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
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Unir y organizar: se agregan varios PDF y TODAS sus hojas salen juntas en una sola vista (cada PDF con su color).
 * Se arrastran con el ratón para cambiarlas de lugar (por ejemplo la hoja 10 al lugar 1, o una hoja de un PDF al
 * medio de otro), se pueden girar, quitar o duplicar, y al final se guardan todas en un solo PDF.
 */
class UnirOrganizarPanel extends BorderPane {
    static final String[] COLORES = { "#1565c0", "#c62828", "#2e7d32", "#6a1b9a", "#d35400", "#00796b", "#ad1457",
            "#455a64", "#7c7a00", "#5d4037" };

    private static final ExecutorService HILO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "unir-miniaturas");
        t.setDaemon(true);
        return t;
    });

    /** Una hoja en pantalla: de qué PDF y qué hoja, y cuánto se giró. */
    private static final class Hoja {
        final File archivo;
        final int pagina;
        int giro;

        Hoja(File archivo, int pagina, int giro) {
            this.archivo = archivo;
            this.pagina = pagina;
            this.giro = giro;
        }

        Hoja copia() {
            return new Hoja(archivo, pagina, giro);
        }

        String clave() {
            return archivo.getAbsolutePath() + "#" + pagina;
        }
    }

    private final List<File> archivos = new ArrayList<>();
    private final Map<File, String> claves = new HashMap<>();
    private final Map<File, Motor.Previa> previas = new LinkedHashMap<>();
    private final Map<File, Integer> colorDe = new HashMap<>();
    private final List<Hoja> hojas = new ArrayList<>();
    private final Set<Integer> seleccion = new TreeSet<>();
    private final Deque<List<Hoja>> deshacer = new ArrayDeque<>(), rehacer = new ArrayDeque<>();
    private final Map<String, Image> imagenes = new HashMap<>();
    private final Map<String, Integer> anchoImagen = new HashMap<>();
    private final Set<String> pedidas = new HashSet<>();
    private Integer ultimo;
    private int origenArrastre = -1;
    private int siguienteColor;

    private final ListView<File> lista = new ListView<>();
    private final FlowPane cuadricula = new FlowPane(10, 12);
    private final ScrollPane scroll = new ScrollPane(cuadricula);
    private final Slider tamano = new Slider(90, 320, Config.numero("unir.tamano", 150));
    private final Label lblSel = new Label("Ninguna hoja elegida.");
    private final Label lblTotal = new Label("");
    private final VBox zona;
    private final StackPane centro;
    private final Button btnGuardar;
    private final List<Button> conHojas = new ArrayList<>();

    UnirOrganizarPanel() {
        Ui.estilo(this);
        // ---------- izquierda: la lista de PDF
        Label t1 = Controles.titulo("1. PDF a unir");
        Button agregar = Ui.boton("Agregar PDF", UniconsLine.FILE_PLUS_ALT, this::elegir);
        agregar.setMaxWidth(Double.MAX_VALUE);
        agregar.setTooltip(ayuda("Agrega uno o varios PDF (con Ctrl o Shift marca varios). Sus hojas se ponen al "
                + "final de la vista de la derecha, con el color de ese PDF. También puede arrastrarlos."));
        lista.setPrefHeight(220);
        lista.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        lista.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(File f, boolean vacio) {
                super.updateItem(f, vacio);
                if (vacio || f == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                Rectangle r = new Rectangle(14, 14, Color.web(color(f)));
                long n = hojas.stream().filter(h -> h.archivo.equals(f)).count();
                Label t = new Label(f.getName() + "  ·  " + n + (n == 1 ? " hoja" : " hojas"));
                // con fondo clarito: se lee igual en tema claro y oscuro
                t.setStyle("-fx-text-fill: " + color(f) + "; -fx-font-weight: bold; -fx-background-color: "
                        + "rgba(255,255,255,0.92); -fx-background-radius: 4; -fx-padding: 1 6 1 6;");
                HBox h = new HBox(8, r, t);
                h.setAlignment(Pos.CENTER_LEFT);
                setText(null);
                setGraphic(h);
            }
        });
        lista.setTooltip(ayuda("Los PDF que agregó, cada uno con su color. Las hojas de la derecha tienen el borde "
                + "del color de su PDF."));
        Button quitarPdf = Ui.boton("Quitar este PDF", UniconsLine.TRASH_ALT, this::quitarPdf);
        quitarPdf.setMaxWidth(Double.MAX_VALUE);
        quitarPdf.setTooltip(ayuda("Saca de la vista TODAS las hojas del PDF marcado en la lista (el archivo no se "
                + "borra de su computadora). Se puede deshacer."));
        Button limpiar = Ui.boton("Empezar de nuevo", UniconsLine.REFRESH, this::limpiar);
        limpiar.setMaxWidth(Double.MAX_VALUE);
        limpiar.setTooltip(ayuda("Quita todos los PDF y todas las hojas para empezar otra unión."));
        Label ayudaUso = Controles.nota("Cómo se usa: agregue los PDF; a la derecha salen todas sus hojas juntas. "
                + "Arrastre una hoja con el ratón para cambiarla de lugar (suéltela a la izquierda o a la derecha de "
                + "otra). Con Ctrl o Shift elige varias y las arrastra juntas. Doble clic: verla en grande. Al final, "
                + "\"Unir y guardar\".");
        ayudaUso.setMinHeight(Region.USE_PREF_SIZE);
        lblTotal.setWrapText(true);
        lblTotal.setStyle("-fx-font-weight: bold;");
        lblTotal.setMinHeight(Region.USE_PREF_SIZE);
        VBox izqArriba = new VBox(6, t1, agregar, lista, quitarPdf, limpiar, ayudaUso);
        izqArriba.setPadding(new Insets(8));
        ScrollPane sIzq = new ScrollPane(izqArriba);
        sIzq.setFitToWidth(true);
        sIzq.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(sIzq, Priority.ALWAYS);
        btnGuardar = Ui.boton("Unir y guardar", UniconsLine.FILE_EXPORT, this::guardar);
        btnGuardar.getStyleClass().addAll("footer-button", "run-button");
        btnGuardar.setMaxWidth(Double.MAX_VALUE);
        btnGuardar.setDisable(true);
        btnGuardar.setTooltip(ayuda("Guarda TODAS las hojas, en el orden en que las ve y con sus giros, en un solo "
                + "PDF nuevo. Los PDF originales no se tocan."));
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-unir"));
        manual.setMaxWidth(Double.MAX_VALUE);
        VBox abajo = new VBox(6, lblTotal, btnGuardar, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(sIzq, abajo);
        izq.setPrefWidth(340);
        izq.setMinWidth(280);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        // ---------- arriba: botones de las hojas
        Button izqG = conHojas(Ui.boton("", UniconsLine.REDO, () -> girarSeleccion(-90)),
                "Gira las hojas elegidas un cuarto de vuelta a la izquierda.");
        izqG.getGraphic().setScaleX(-1);
        Button derG = conHojas(Ui.boton("", UniconsLine.REDO, () -> girarSeleccion(90)),
                "Gira las hojas elegidas un cuarto de vuelta a la derecha.");
        Button dup = conHojas(Ui.boton("Duplicar", UniconsLine.COPY_ALT, this::duplicarSeleccion),
                "Pone una copia de cada hoja elegida justo después de ella.");
        Button quitar = conHojas(Ui.boton("Quitar", UniconsLine.TRASH_ALT, this::quitarSeleccion),
                "Quita las hojas elegidas (no salen en el PDF unido). Tecla Supr. Se puede deshacer.");
        Button alInicio = conHojas(Ui.boton("Al inicio", UniconsLine.ANGLE_DOUBLE_LEFT, () -> moverSeleccionA(0)),
                "Lleva las hojas elegidas al principio de todo.");
        Button alFinal = conHojas(Ui.boton("Al final", UniconsLine.ANGLE_DOUBLE_RIGHT,
                () -> moverSeleccionA(hojas.size())), "Lleva las hojas elegidas al final de todo.");
        Button aPos = conHojas(Ui.boton("Mover a…", UniconsLine.ARROW_UP, this::moverAPosicion),
                "Escriba el número de hoja donde quiere poner las hojas elegidas (por ejemplo, de la 500 a la 1) y "
                        + "se van solas hasta ahí, sin arrastrar.");
        Button todo = conHojas(Ui.boton("Elegir todas", UniconsLine.CHECK_SQUARE, this::seleccionarTodo),
                "Elige todas las hojas (Ctrl + A).");
        Button des = Ui.boton("", UniconsLine.REDO, this::deshacer);
        des.getGraphic().setScaleX(-1);
        des.setTooltip(ayuda("Deshacer el último cambio (Ctrl + Z)."));
        Button reh = Ui.boton("", UniconsLine.REDO, this::rehacer);
        reh.setTooltip(ayuda("Rehacer (Ctrl + Y)."));
        tamano.setPrefWidth(120);
        tamano.setTooltip(ayuda("El tamaño de las miniaturas."));
        tamano.valueProperty().addListener((o, a, b) -> {
            Config.poner("unir.tamano", b.intValue());
            redibujar();
        });
        Label lt = new Label("Tamaño");
        HBox barra = new HBox(6, izqG, derG, dup, quitar, sep(), alInicio, alFinal, aPos, sep(), todo, sep(), des, reh,
                sep(), lt, tamano);
        barra.setAlignment(Pos.CENTER_LEFT);
        barra.setPadding(new Insets(6, 8, 4, 8));
        lblSel.setPadding(new Insets(0, 8, 4, 8));
        lblSel.setStyle("-fx-font-weight: bold;");
        VBox arriba = new VBox(barra, lblSel);
        ScrollPane sb = new ScrollPane(arriba);
        sb.setFitToHeight(true);
        sb.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        sb.setStyle("-fx-background-color: transparent;");

        cuadricula.setPadding(new Insets(12));
        scroll.setFitToWidth(true);
        autoDesplazar.setCycleCount(javafx.animation.Animation.INDEFINITE);
        scroll.addEventFilter(javafx.scene.input.DragEvent.DRAG_OVER, this::vigilarBordes);
        scroll.addEventFilter(javafx.scene.input.DragEvent.DRAG_EXITED, e -> velocidad = 0);
        scroll.addEventFilter(javafx.scene.input.DragEvent.DRAG_DROPPED, e -> velocidad = 0);
        scroll.vvalueProperty().addListener((o, a, b) -> pedirVisibles());
        scroll.heightProperty().addListener((o, a, b) -> pedirVisibles());
        scroll.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE) {
                quitarSeleccion();
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.Z) {
                deshacer();
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.Y) {
                rehacer();
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.A) {
                seleccionarTodo();
            }
        });
        Label z1 = new Label("Arrastre aquí los PDF que quiere unir");
        z1.setStyle("-fx-font-size: 1.25em; -fx-font-weight: bold;");
        Label z2 = new Label("Todas sus hojas salen juntas: las acomoda con el ratón y las une en un solo PDF.");
        z2.setWrapText(true);
        zona = new VBox(10, z1, z2, Ui.boton("Agregar PDF", UniconsLine.FILE_PLUS_ALT, this::elegir));
        zona.setAlignment(Pos.CENTER);
        zona.setPadding(new Insets(30));
        zona.setMaxSize(520, 200);
        zona.getStyleClass().add("foliado-zona");
        centro = new StackPane(scroll, zona);
        centro.setStyle("-fx-background-color: rgba(127,127,127,0.12);");
        BorderPane der = new BorderPane(centro);
        der.setTop(sb);
        setCenter(der);
        BorderPane.setMargin(der, new Insets(0, 0, 0, 4));
        for (Node n : List.of(centro, cuadricula, zona, lista)) {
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

    private Button conHojas(Button b, String ayuda) {
        b.setTooltip(ayuda(ayuda));
        conHojas.add(b);
        return b;
    }

    private static Separator sep() {
        return new Separator(javafx.geometry.Orientation.VERTICAL);
    }

    private static Tooltip ayuda(String t) {
        return HerramientaSimple.ayuda(t);
    }

    private String color(File f) {
        Integer k = colorDe.get(f);
        return COLORES[(k == null ? 0 : k) % COLORES.length];
    }

    // ------------------------------------------------------------ archivos
    private void elegir() {
        List<File> f = Ui.elegirPdfs(this, true);
        if (f != null && !f.isEmpty()) {
            recibir(f);
        }
    }

    void recibir(List<File> rutas) {
        List<File> pdfs = new ArrayList<>();
        for (File f : rutas) {
            if (f.isDirectory()) {
                File[] dentro = f.listFiles((d, n) -> n.toLowerCase().endsWith(".pdf"));
                if (dentro != null) {
                    java.util.Arrays.sort(dentro);
                    pdfs.addAll(List.of(dentro));
                }
            } else if (f.isFile() && f.getName().toLowerCase().endsWith(".pdf")) {
                pdfs.add(f);
            }
        }
        if (pdfs.isEmpty()) {
            Ui.aviso(this, "Eso no es un PDF. Agregue archivos .pdf (o una carpeta con PDF).");
            return;
        }
        antes();
        List<String> malos = new ArrayList<>();
        for (File pdf : pdfs) {
            if (previas.containsKey(pdf) && sigueIgual(pdf)) {
                // el mismo PDF otra vez: sus hojas se agregan de nuevo al final
                agregarHojas(pdf);
                continue;
            }
            if (previas.containsKey(pdf)) {
                // el archivo cambió en el disco desde que se abrió: se suelta el viejo y se abre de nuevo
                soltar(pdf);
                archivos.remove(pdf);
                hojas.removeIf(h -> h.archivo.equals(pdf));
            }
            String c = null;
            if (Motor.pideClave(pdf)) {
                c = Ui.pedirClave(this, pdf.getName(), null);
                if (c == null) {
                    continue;
                }
            }
            try {
                Motor.Previa p = Ui.abrirPrevia(this, pdf, c);
                previas.put(pdf, p);
                claves.put(pdf, c);
                huellas.put(pdf, huella(pdf));
                colorDe.computeIfAbsent(pdf, k -> siguienteColor++);
                if (!archivos.contains(pdf)) {
                    archivos.add(pdf);
                }
                agregarHojas(pdf);
            } catch (Exception e) {
                malos.add(pdf.getName() + ": " + Ui.textoError(e));
            }
        }
        actualizar();
        if (!malos.isEmpty()) {
            Ui.aviso(this, "No se pudieron agregar:\n\n" + String.join("\n", malos));
        }
    }

    private void agregarHojas(File pdf) {
        Motor.Previa p = previas.get(pdf);
        for (int i = 0; i < p.hojas(); i++) {
            hojas.add(new Hoja(pdf, i, 0));
        }
    }

    private final Map<File, String> huellas = new java.util.HashMap<>();

    private static String huella(File f) {
        return f.length() + ":" + f.lastModified();
    }

    private boolean sigueIgual(File f) {
        String h = huellas.get(f);
        return h == null || h.equals(huella(f));
    }

    /** Suelta por completo un PDF: cierra su vista previa (así Windows lo libera) y borra sus miniaturas guardadas. */
    private void soltar(File f) {
        Motor.Previa p = previas.remove(f);
        huellas.remove(f);
        String pref = f.getPath() + "#";
        imagenes.keySet().removeIf(k -> k.startsWith(pref));
        anchoImagen.keySet().removeIf(k -> k.startsWith(pref));
        pedidas.removeIf(k -> k.startsWith(pref));
        if (p != null) {
            HILO.submit(() -> {
                try {
                    p.close();
                } catch (Exception e) {
                    // nada
                }
            });
        }
    }

    /** Si una lista de hojas (por deshacer/rehacer) usa un PDF que ya se soltó, lo abre otra vez. */
    private void reabrirFaltantes(List<Hoja> lista) {
        for (Hoja h : lista) {
            if (!previas.containsKey(h.archivo)) {
                try {
                    previas.put(h.archivo, new Motor.Previa(h.archivo, claves.get(h.archivo)));
                    huellas.put(h.archivo, huella(h.archivo));
                } catch (Exception e) {
                    // si ya no se puede abrir, sus hojas se verán vacías
                }
            }
            if (!archivos.contains(h.archivo)) {
                archivos.add(h.archivo);
            }
        }
    }

    private void quitarPdf() {
        List<File> marcados = new ArrayList<>(lista.getSelectionModel().getSelectedItems());
        if (marcados.isEmpty()) {
            Ui.aviso(this, "Marque en la lista el PDF que quiere quitar (con Ctrl o Shift, varios).");
            return;
        }
        antes();
        for (File f : marcados) {
            hojas.removeIf(h -> h.archivo.equals(f));
            archivos.remove(f);
            soltar(f);
        }
        seleccion.clear();
        actualizar();
    }

    private void limpiar() {
        if (!hojas.isEmpty() && !Ui.pregunta(this, "¿Quitar todos los PDF y empezar de nuevo?", "Empezar de nuevo")) {
            return;
        }
        List<Motor.Previa> viejas = new ArrayList<>(previas.values());
        HILO.submit(() -> viejas.forEach(p -> {
            try {
                p.close();
            } catch (Exception e) {
                // nada
            }
        }));
        previas.clear();
        huellas.clear();
        archivos.clear();
        claves.clear();
        colorDe.clear();
        hojas.clear();
        seleccion.clear();
        deshacer.clear();
        rehacer.clear();
        imagenes.clear();
        anchoImagen.clear();
        pedidas.clear();
        siguienteColor = 0;
        actualizar();
    }

    // ------------------------------------------------------------ cuadrícula
    private int lado() {
        return (int) Math.round(tamano.getValue());
    }

    private void actualizar() {
        // los PDF que ya no tienen ninguna hoja en la vista siguen en la lista (se pueden volver a ver con
        // deshacer); se muestran con 0 hojas
        lista.getItems().setAll(archivos);
        lista.refresh();
        seleccion.removeIf(i -> i >= hojas.size());
        boolean hay = !hojas.isEmpty();
        zona.setVisible(!hay);
        zona.setManaged(!hay);
        btnGuardar.setDisable(!hay);
        conHojas.forEach(b -> b.setDisable(!hay));
        lblTotal.setText(hay ? "El PDF unido queda con " + hojas.size() + (hojas.size() == 1 ? " hoja" : " hojas")
                + ", de " + hojas.stream().map(h -> h.archivo).distinct().count() + " PDF." : "");
        if (seleccion.isEmpty()) {
            lblSel.setText(hay ? "Ninguna hoja elegida. Clic en una hoja para elegirla; arrástrela para moverla." :
                    "Agregue los PDF que quiere unir.");
        } else {
            lblSel.setText(seleccion.size() == 1 ? "Hoja elegida: " + (seleccion.iterator().next() + 1) :
                    seleccion.size() + " hojas elegidas: " + Motor.textoHojas(seleccion));
        }
        redibujar();
    }

    private void redibujar() {
        List<Node> celdas = new ArrayList<>();
        for (int pos = 0; pos < hojas.size(); pos++) {
            celdas.add(celda(pos));
        }
        cuadricula.getChildren().setAll(celdas);
        Platform.runLater(this::pedirVisibles);
    }

    private Node celda(int pos) {
        Hoja h = hojas.get(pos);
        int lado = lado();
        ImageView iv = new ImageView();
        iv.setPreserveRatio(true);
        iv.setFitWidth(lado - 12);
        iv.setFitHeight(lado - 12);
        iv.setSmooth(true);
        iv.setRotate(h.giro);
        Image img = imagenes.get(h.clave());
        if (img != null) {
            iv.setImage(img);
        }
        StackPane marco = new StackPane(iv);
        marco.setPrefSize(lado, lado);
        marco.setMinSize(lado, lado);
        marco.setMaxSize(lado, lado);
        boolean elegida = seleccion.contains(pos);
        String c = color(h.archivo);
        marco.setStyle("-fx-background-color: " + (elegida ? "rgba(43,125,233,0.18)" : "white") + "; "
                + "-fx-border-color: " + (elegida ? "#2b7de9" : c) + "; -fx-border-width: " + (elegida ? 4 : 3)
                + "; -fx-background-radius: 4; -fx-border-radius: 4;");
        if (img == null) {
            Label cargando = new Label("Hoja " + (h.pagina + 1) + "…");
            cargando.setOpacity(0.5);
            marco.getChildren().add(cargando);
        }
        HBox botones = new HBox(3, botonChico(UniconsLine.REDO, "Girar a la izquierda", true, () -> girar(pos, -90)),
                botonChico(UniconsLine.REDO, "Girar a la derecha", false, () -> girar(pos, 90)),
                botonChico(UniconsLine.TRASH_ALT, "Quitar", false, () -> quitar(List.of(pos))));
        botones.setAlignment(Pos.TOP_CENTER);
        botones.setPadding(new Insets(4));
        botones.setPickOnBounds(false);
        botones.setVisible(false);
        StackPane.setAlignment(botones, Pos.TOP_CENTER);
        marco.getChildren().add(botones);
        if (h.giro % 360 != 0) {
            Label g = new Label("↻ " + (h.giro > 180 ? h.giro - 360 : h.giro) + "°");
            g.setStyle("-fx-background-color: #e8a400; -fx-text-fill: white; -fx-padding: 1 5 1 5; "
                    + "-fx-background-radius: 3; -fx-font-size: 0.85em;");
            StackPane.setAlignment(g, Pos.BOTTOM_RIGHT);
            StackPane.setMargin(g, new Insets(4));
            marco.getChildren().add(g);
        }
        Label numero = new Label((pos + 1) + "");
        numero.setStyle("-fx-font-weight: bold;" + (elegida ? " -fx-text-fill: #2b7de9;" : ""));
        Label origen = new Label(Motor.sinExtension(h.archivo.getName()) + " · hoja " + (h.pagina + 1));
        origen.setMaxWidth(lado + 10);
        origen.setStyle("-fx-text-fill: white; -fx-background-color: " + c + "; -fx-padding: 1 6 1 6; "
                + "-fx-background-radius: 3; -fx-font-size: 0.82em;");
        VBox celda = new VBox(3, marco, numero, origen);
        celda.setAlignment(Pos.TOP_CENTER);
        celda.setUserData(pos);
        celda.setOnMouseEntered(e -> botones.setVisible(true));
        celda.setOnMouseExited(e -> botones.setVisible(false));
        celda.setOnMouseClicked(e -> clic(e, pos));
        Tooltip.install(celda, new Tooltip("Lugar " + (pos + 1) + " · " + h.archivo.getName() + ", hoja "
                + (h.pagina + 1) + "\nArrástrela para cambiarla de lugar. Doble clic: verla en grande."));
        celda.setOnDragDetected(e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            origenArrastre = pos;
            autoDesplazar.play();
            Dragboard db = celda.startDragAndDrop(TransferMode.MOVE);
            ClipboardContent cc = new ClipboardContent();
            cc.putString("hoja:" + pos);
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
                autoDesplazar.stop();
                e.setDropCompleted(true);
                e.consume();
            }
        });
        celda.setOnDragDone(e -> {
            origenArrastre = -1;
            velocidad = 0;
            autoDesplazar.stop();
        });
        return celda;
    }

    private Button botonChico(Ikon icono, String ayuda, boolean alReves, Runnable accion) {
        Button b = Ui.boton("", icono, accion);
        if (alReves) {
            b.getGraphic().setScaleX(-1);
        }
        b.setTooltip(new Tooltip(ayuda));
        boolean quitarB = icono == UniconsLine.TRASH_ALT;
        b.setStyle("-fx-background-color: " + (quitarB ? "#d32f2f" : "#1f6fd1") + "; -fx-border-color: "
                + "rgba(0,0,0,0.35); -fx-border-radius: 4; -fx-background-radius: 4; -fx-padding: 4 6 4 6;");
        if (b.getGraphic() instanceof org.kordamp.ikonli.javafx.FontIcon fi) {
            fi.setIconColor(Color.WHITE);
            fi.setIconSize(16);
        }
        b.setFocusTraversable(false);
        return b;
    }

    private void pedirVisibles() {
        if (hojas.isEmpty() || scroll.getScene() == null) {
            return;
        }
        Bounds vista = scroll.localToScene(scroll.getLayoutBounds());
        int lado = lado();
        for (Node n : cuadricula.getChildren()) {
            Bounds b = n.localToScene(n.getLayoutBounds());
            if (!b.intersects(vista.getMinX(), vista.getMinY() - 400, vista.getWidth(), vista.getHeight() + 800)) {
                continue;
            }
            int pos = (Integer) n.getUserData();
            if (pos >= hojas.size()) {
                continue;
            }
            Hoja h = hojas.get(pos);
            Integer hecho = anchoImagen.get(h.clave());
            if ((hecho == null || hecho < lado * 0.9) && pedidas.add(h.clave())) {
                pedirImagen(h, lado);
            }
        }
    }

    private void pedirImagen(Hoja h, int lado) {
        Motor.Previa p = previas.get(h.archivo);
        String clave = h.clave();
        if (p == null) {
            pedidas.remove(clave);
            return;
        }
        int px = (int) Math.min(900, lado * 1.25);
        int pagina = h.pagina;
        HILO.submit(() -> {
            try {
                var fx = Ui.imagenFx(p.imagen(pagina, px, null));
                Platform.runLater(() -> {
                    pedidas.remove(clave);
                    if (!previas.containsValue(p)) {
                        return;
                    }
                    imagenes.put(clave, fx);
                    anchoImagen.put(clave, px);
                    for (Node n : cuadricula.getChildren()) {
                        int pos = (Integer) n.getUserData();
                        if (pos < hojas.size() && hojas.get(pos).clave().equals(clave)) {
                            StackPane marco = (StackPane) ((VBox) n).getChildren().get(0);
                            ((ImageView) marco.getChildren().get(0)).setImage(fx);
                            marco.getChildren().removeIf(x -> x instanceof Label l && l.getText().startsWith("Hoja "));
                        }
                    }
                });
            } catch (Exception e) {
                Platform.runLater(() -> pedidas.remove(clave));
            }
        });
    }

    // ------------------------------------------------------------ elegir y cambiar
    private void clic(MouseEvent e, int pos) {
        if (e.getButton() != MouseButton.PRIMARY) {
            return;
        }
        scroll.requestFocus();
        if (e.getClickCount() == 2) {
            verEnGrande(pos);
            return;
        }
        if (e.isShiftDown() && ultimo != null) {
            if (!e.isShortcutDown()) {
                seleccion.clear();
            }
            for (int i = Math.min(ultimo, pos); i <= Math.max(ultimo, pos); i++) {
                seleccion.add(i);
            }
        } else if (e.isShortcutDown()) {
            if (!seleccion.remove(pos)) {
                seleccion.add(pos);
            }
            ultimo = pos;
        } else {
            seleccion.clear();
            seleccion.add(pos);
            ultimo = pos;
        }
        actualizar();
    }

    private void seleccionarTodo() {
        seleccion.clear();
        for (int i = 0; i < hojas.size(); i++) {
            seleccion.add(i);
        }
        actualizar();
    }

    private List<Hoja> estado() {
        List<Hoja> r = new ArrayList<>();
        hojas.forEach(h -> r.add(h.copia()));
        return r;
    }

    private void antes() {
        deshacer.push(estado());
        if (deshacer.size() > 200) {
            deshacer.removeLast();
        }
        rehacer.clear();
    }

    private void deshacer() {
        if (!deshacer.isEmpty()) {
            rehacer.push(estado());
            List<Hoja> e = deshacer.pop();
            reabrirFaltantes(e);
            hojas.clear();
            hojas.addAll(e);
            seleccion.clear();
            actualizar();
        }
    }

    private void rehacer() {
        if (!rehacer.isEmpty()) {
            deshacer.push(estado());
            List<Hoja> e = rehacer.pop();
            reabrirFaltantes(e);
            hojas.clear();
            hojas.addAll(e);
            seleccion.clear();
            actualizar();
        }
    }

    private void girar(int pos, int grados) {
        antes();
        Hoja h = hojas.get(pos);
        h.giro = ((h.giro + grados) % 360 + 360) % 360;
        actualizar();
    }

    private void girarSeleccion(int grados) {
        if (seleccion.isEmpty()) {
            Ui.aviso(this, "Primero elija una o varias hojas (clic; con Ctrl o Shift, varias).");
            return;
        }
        antes();
        for (int i : seleccion) {
            Hoja h = hojas.get(i);
            h.giro = ((h.giro + grados) % 360 + 360) % 360;
        }
        actualizar();
    }

    private void quitarSeleccion() {
        if (seleccion.isEmpty()) {
            return;
        }
        quitar(new ArrayList<>(seleccion));
    }

    private void quitar(List<Integer> posiciones) {
        antes();
        List<Integer> orden = new ArrayList<>(posiciones);
        orden.sort((a, b) -> b - a);
        for (int i : orden) {
            if (i < hojas.size()) {
                hojas.remove(i);
            }
        }
        seleccion.clear();
        actualizar();
    }

    private void duplicarSeleccion() {
        if (seleccion.isEmpty()) {
            Ui.aviso(this, "Primero elija una o varias hojas.");
            return;
        }
        antes();
        List<Integer> orden = new ArrayList<>(seleccion);
        orden.sort((a, b) -> b - a);
        for (int i : orden) {
            hojas.add(i + 1, hojas.get(i).copia());
        }
        seleccion.clear();
        actualizar();
    }

    private void moverSeleccionA(int lugar) {
        if (seleccion.isEmpty()) {
            Ui.aviso(this, "Primero elija una o varias hojas.");
            return;
        }
        mover(seleccion.iterator().next(), lugar);
    }

    /** Mueve la hoja 'desde' (o todas las elegidas, si 'desde' es una de ellas) para que queden antes del lugar
     * 'hasta' (0 = al principio, total = al final). */
    void mover(int desde, int hasta) {
        List<Integer> mover = seleccion.contains(desde) ? new ArrayList<>(seleccion) : List.of(desde);
        int antesDelDestino = 0;
        for (Integer i : mover) {
            if (i < hasta) {
                antesDelDestino++;
            }
        }
        reubicar(mover, hasta - antesDelDestino);
    }

    /** Pone las hojas 'mover' juntas de modo que la primera quede en la posición 'destino' (0 = la primera de todas). */
    private void reubicar(List<Integer> mover, int destinoPedido) {
        antes();
        List<Integer> orden = new ArrayList<>(mover);
        java.util.Collections.sort(orden);
        List<Hoja> movidas = new ArrayList<>();
        for (Integer i : orden) {
            movidas.add(hojas.get(i));
        }
        List<Hoja> resto = new ArrayList<>();
        for (int i = 0; i < hojas.size(); i++) {
            if (!orden.contains(i)) {
                resto.add(hojas.get(i));
            }
        }
        int destino = Math.max(0, Math.min(resto.size(), destinoPedido));
        resto.addAll(destino, movidas);
        hojas.clear();
        hojas.addAll(resto);
        seleccion.clear();
        for (int k = 0; k < movidas.size(); k++) {
            seleccion.add(destino + k);
        }
        ultimo = destino;
        actualizar();
        irA(destino);
    }

    /** Lleva las hojas elegidas a la posición que se pida (número de hoja, empezando en 1). */
    void colocarEn(int numero) {
        if (seleccion.isEmpty()) {
            Ui.aviso(this, "Primero elija una o varias hojas (clic; con Ctrl o Shift, varias).");
            return;
        }
        reubicar(new ArrayList<>(seleccion), numero - 1);
    }

    private void moverAPosicion() {
        if (seleccion.isEmpty()) {
            Ui.aviso(this, "Primero elija una o varias hojas (clic; con Ctrl o Shift, varias).");
            return;
        }
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog("1");
        Window w = Ui.ventana(this);
        if (w != null) {
            d.initOwner(w);
        }
        d.setTitle("Mover a la posición");
        d.setHeaderText("¿En qué número de hoja quiere ponerla? (1 a " + hojas.size() + ")");
        d.setContentText("Posición:");
        d.showAndWait().ifPresent(t -> {
            try {
                int n = Integer.parseInt(t.trim().replace(".", "").replace(",", ""));
                colocarEn(Math.max(1, Math.min(hojas.size(), n)));
            } catch (NumberFormatException e) {
                Ui.aviso(this, "Escriba solo un número, por ejemplo 1.");
            }
        });
    }

    /** Baja o sube la vista hasta que se vea la hoja de ese lugar. */
    private void irA(int pos) {
        Platform.runLater(() -> Platform.runLater(() -> {
            if (pos < 0 || pos >= cuadricula.getChildren().size()) {
                return;
            }
            cuadricula.applyCss();
            cuadricula.layout();
            Node n = cuadricula.getChildren().get(pos);
            double alto = cuadricula.getBoundsInLocal().getHeight();
            double vista = scroll.getViewportBounds().getHeight();
            if (alto <= vista) {
                scroll.setVvalue(0);
                return;
            }
            double y = n.getBoundsInParent().getMinY() + n.getBoundsInParent().getHeight() / 2 - vista / 2;
            scroll.setVvalue(Math.max(0, Math.min(1, y / (alto - vista))));
        }));
    }

    // --- subir o bajar solo cuando se arrastra una hoja cerca del borde
    private double velocidad = 0;
    private final javafx.animation.Timeline autoDesplazar = new javafx.animation.Timeline(
            new javafx.animation.KeyFrame(javafx.util.Duration.millis(25), e -> {
                double alto = cuadricula.getBoundsInLocal().getHeight();
                double vista = scroll.getViewportBounds().getHeight();
                if (velocidad != 0 && alto > vista) {
                    scroll.setVvalue(Math.max(0, Math.min(1, scroll.getVvalue() + velocidad / (alto - vista))));
                }
            }));
    private void vigilarBordes(javafx.scene.input.DragEvent e) {
        if (origenArrastre < 0) {
            velocidad = 0;
            return;
        }
        double y = e.getY() - scroll.getBoundsInLocal().getMinY();
        double h = scroll.getHeight();
        double zonaBorde = Math.min(110, h / 3);
        if (y < zonaBorde) {
            velocidad = -(8 + 40 * (zonaBorde - Math.max(0, y)) / zonaBorde);
        } else if (y > h - zonaBorde) {
            velocidad = 8 + 40 * (y - (h - zonaBorde)) / zonaBorde;
        } else {
            velocidad = 0;
        }
    }

    private void verEnGrande(int inicio) {
        Stage s = new Stage();
        s.initModality(Modality.WINDOW_MODAL);
        Window w = Ui.ventana(this);
        if (w != null) {
            s.initOwner(w);
        }
        int[] pos = { inicio };
        ImageView iv = new ImageView();
        iv.setPreserveRatio(true);
        StackPane area = new StackPane(iv);
        area.setStyle("-fx-background-color: #5a5a5a;");
        area.setPrefSize(900, 700);
        iv.fitWidthProperty().bind(area.widthProperty().subtract(30));
        iv.fitHeightProperty().bind(area.heightProperty().subtract(30));
        Label lbl = new Label();
        lbl.setStyle("-fx-font-weight: bold;");
        Runnable[] mostrar = new Runnable[1];
        mostrar[0] = () -> {
            Hoja h = hojas.get(pos[0]);
            lbl.setText("Lugar " + (pos[0] + 1) + " de " + hojas.size() + "  ·  " + h.archivo.getName() + ", hoja "
                    + (h.pagina + 1));
            iv.setRotate(h.giro);
            Motor.Previa p = previas.get(h.archivo);
            HILO.submit(() -> {
                try {
                    var fx = Ui.imagenFx(p.imagen(h.pagina, 1400, null));
                    Platform.runLater(() -> iv.setImage(fx));
                } catch (Exception e) {
                    // nada
                }
            });
        };
        Button ant = Ui.boton("Anterior", UniconsLine.ANGLE_LEFT, () -> {
            if (pos[0] > 0) {
                pos[0]--;
                mostrar[0].run();
            }
        });
        Button sig = Ui.boton("Siguiente", UniconsLine.ANGLE_RIGHT, () -> {
            if (pos[0] < hojas.size() - 1) {
                pos[0]++;
                mostrar[0].run();
            }
        });
        Button cerrar = Ui.boton("Cerrar", s::close);
        HBox barra = new HBox(8, ant, sig, lbl, new Region(), cerrar);
        HBox.setHgrow(barra.getChildren().get(3), Priority.ALWAYS);
        barra.setAlignment(Pos.CENTER_LEFT);
        barra.setPadding(new Insets(8));
        BorderPane bp = new BorderPane(area);
        bp.setTop(barra);
        bp.getStyleClass().addAll(Style.CONTAINER.css());
        Scene sc = new Scene(bp, 950, 780);
        if (w != null && w.getScene() != null) {
            sc.getStylesheets().addAll(w.getScene().getStylesheets());
        }
        s.setTitle("Ver en grande");
        s.setScene(sc);
        mostrar[0].run();
        s.show();
    }

    // ------------------------------------------------------------ guardar
    private void guardar() {
        if (hojas.isEmpty()) {
            return;
        }
        File primero = hojas.get(0).archivo;
        File sug = new File(primero.getAbsoluteFile().getParentFile(), "unido.pdf");
        File salida = Ui.guardarComo(this, sug, "PDF", ".pdf", "Guardar el PDF unido");
        if (salida == null) {
            return;
        }
        if (archivos.stream().anyMatch(f -> f.getAbsoluteFile().equals(salida.getAbsoluteFile()))) {
            Ui.aviso(this, "Elija otro nombre: así no se reemplaza uno de los PDF que está uniendo.");
            return;
        }
        List<Motor.HojaArmada> lista = new ArrayList<>();
        for (Hoja h : hojas) {
            lista.add(new Motor.HojaArmada(h.archivo, h.pagina, h.giro, 0, 0));
        }
        Map<File, String> cl = new HashMap<>(claves);
        Ui.enSegundoPlano(this, "Uniendo", false, p -> {
            Motor.armar(primero, cl, lista, salida,
                    (h, t) -> p.poner(t == 0 ? 1 : (double) h / t, "Hoja " + Math.min(h + 1, t) + " de " + t));
            return salida;
        }, r -> Ui.terminado(this, r, "PDF unido", hojas.size() + (hojas.size() == 1 ? " hoja" : " hojas") + " de "
                + hojas.stream().map(h -> h.archivo).distinct().count() + " PDF, en el orden que usted dejó."), null);
    }

    // ------------------------------------------------------------ para las pruebas
    void colocarEnParaPrueba(int desdePos, int numero) {
        seleccion.clear();
        seleccion.add(desdePos);
        colocarEn(numero);
    }

    void quitarPdfParaPrueba(File f) {
        lista.getSelectionModel().clearSelection();
        lista.getSelectionModel().select(f);
        quitarPdf();
    }

    int cuantasHojasParaPrueba() {
        return hojas.size();
    }

    String ordenParaPrueba() {
        StringBuilder sb = new StringBuilder();
        for (Hoja h : hojas) {
            sb.append(sb.isEmpty() ? "" : ",").append(Motor.sinExtension(h.archivo.getName())).append(':')
                    .append(h.pagina + 1);
        }
        return sb.toString();
    }

    void guardarParaPrueba(File salida) throws Exception {
        List<Motor.HojaArmada> lista = new ArrayList<>();
        for (Hoja h : hojas) {
            lista.add(new Motor.HojaArmada(h.archivo, h.pagina, h.giro, 0, 0));
        }
        Motor.armar(hojas.get(0).archivo, new HashMap<>(claves), lista, salida, null);
    }
}
