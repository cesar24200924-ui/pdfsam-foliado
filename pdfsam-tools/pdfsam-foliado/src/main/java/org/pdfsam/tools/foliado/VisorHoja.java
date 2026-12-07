/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * La hoja en grande, con una "capa" encima para dibujar (firmas, recortes, resaltados, notas...). Todo se maneja en
 * PUNTOS de la hoja tal como SE VE (0,0 arriba a la izquierda), que es lo que entiende el motor extra.
 * <p>
 * Modos del ratón: "rect" (arrastrar dibuja un rectángulo y llama a alRect), "punto" (un clic llama a alPunto) o
 * "libre" (la pantalla maneja ella misma los eventos de la capa).
 */
class VisorHoja extends StackPane {
    private static final ExecutorService HILO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "visor-hoja");
        t.setDaemon(true);
        return t;
    });

    private final ImageView imagen = new ImageView();
    /** La capa para dibujar encima, del mismo tamaño que la hoja en pantalla. */
    final Pane capa = new Pane();
    private final StackPane hoja = new StackPane(imagen, capa);
    private final Rectangle guia = new Rectangle();
    private final PauseTransition espera = new PauseTransition(Duration.millis(120));
    private final AtomicLong turno = new AtomicLong();
    private Motor.Previa previa;
    private int indice;
    /** píxeles de pantalla por punto de la hoja */
    private double esc = 1;
    private double ancho = 612, alto = 792;
    String modo = "rect";
    Consumer<double[]> alRect;
    Consumer<double[]> alPunto;
    /** Se llama después de cada dibujo (para volver a poner lo de la capa). */
    Runnable alRedibujar = () -> {
    };
    private double ix, iy;
    private boolean arrastrando;

    VisorHoja() {
        setStyle("-fx-background-color: rgba(127,127,127,0.14);");
        setMinSize(200, 200);
        setPrefSize(200, 200);
        imagen.setPreserveRatio(false);
        imagen.setStyle("-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.35), 10, 0, 0, 2);");
        hoja.setMaxSize(javafx.scene.layout.Region.USE_PREF_SIZE, javafx.scene.layout.Region.USE_PREF_SIZE);
        capa.setPickOnBounds(true);
        guia.setFill(Color.web("#2b7de9", 0.12));
        guia.setStroke(Color.web("#2b7de9"));
        guia.getStrokeDashArray().addAll(5.0, 4.0);
        guia.setManaged(false);
        guia.setVisible(false);
        getChildren().add(hoja);
        StackPane.setAlignment(hoja, Pos.CENTER);
        setPadding(new Insets(14));
        Rectangle recorte = new Rectangle();
        recorte.widthProperty().bind(widthProperty());
        recorte.heightProperty().bind(heightProperty());
        setClip(recorte);
        widthProperty().addListener((o, a, b) -> espera.playFromStart());
        heightProperty().addListener((o, a, b) -> espera.playFromStart());
        espera.setOnFinished(e -> dibujar());
        capa.setOnMousePressed(this::presionar);
        capa.setOnMouseDragged(this::mover);
        capa.setOnMouseReleased(this::soltar);
    }

    void poner(Motor.Previa p, int i) {
        this.previa = p;
        this.indice = i;
        dibujar();
    }

    boolean hayPdf() {
        return previa != null;
    }

    int indice() {
        return indice;
    }

    int total() {
        return previa == null ? 0 : previa.hojas();
    }

    /** Tamaño de la hoja que se ve, en puntos (como se ve). */
    double[] tamano() {
        return new double[] { ancho, alto };
    }

    double escala() {
        return esc;
    }

    void dibujar() {
        if (previa == null) {
            imagen.setImage(null);
            capa.getChildren().clear();
            return;
        }
        float[] t = previa.tamano(indice);
        ancho = t[0];
        alto = t[1];
        double w = Math.max(50, getWidth() - 30), h = Math.max(50, getHeight() - 30);
        esc = Math.min(w / ancho, h / alto);
        double pw = ancho * esc, ph = alto * esc;
        hoja.setPrefSize(pw, ph);
        hoja.setMinSize(pw, ph);
        hoja.setMaxSize(pw, ph);
        imagen.setFitWidth(pw);
        imagen.setFitHeight(ph);
        capa.setPrefSize(pw, ph);
        alRedibujar.run();
        long t2 = turno.incrementAndGet();
        Motor.Previa p = previa;
        int i = indice;
        int px = (int) Math.min(2400, Math.max(200, pw * 1.4));
        HILO.submit(() -> {
            try {
                Image img = Ui.imagenFx(p.imagen(i, px, null));
                Platform.runLater(() -> {
                    if (turno.get() == t2) {
                        imagen.setImage(img);
                    }
                });
            } catch (Exception e) {
                // nada
            }
        });
    }

    // ------------------------------------------------------------ medidas
    /** Pantalla (de la capa) -> puntos de la hoja. */
    double[] aPuntos(double x, double y) {
        return new double[] { Math.max(0, Math.min(ancho, x / esc)), Math.max(0, Math.min(alto, y / esc)) };
    }

    /** Puntos de la hoja -> pantalla (de la capa). */
    double[] aPantalla(double x, double y) {
        return new double[] { x * esc, y * esc };
    }

    /** Un rectángulo en puntos -> {x, y, ancho, alto} en pantalla. */
    double[] rectPantalla(double[] r) {
        double x0 = Math.min(r[0], r[2]), y0 = Math.min(r[1], r[3]);
        return new double[] { x0 * esc, y0 * esc, Math.abs(r[2] - r[0]) * esc, Math.abs(r[3] - r[1]) * esc };
    }

    // ------------------------------------------------------------ ratón
    private void presionar(MouseEvent e) {
        if (previa == null || e.getButton() != MouseButton.PRIMARY || "libre".equals(modo)) {
            return;
        }
        if ("punto".equals(modo)) {
            if (alPunto != null) {
                alPunto.accept(aPuntos(e.getX(), e.getY()));
            }
            e.consume();
            return;
        }
        ix = e.getX();
        iy = e.getY();
        arrastrando = true;
        guia.setX(ix);
        guia.setY(iy);
        guia.setWidth(0);
        guia.setHeight(0);
        if (!capa.getChildren().contains(guia)) {
            capa.getChildren().add(guia);
        }
        guia.setVisible(true);
        e.consume();
    }

    private void mover(MouseEvent e) {
        if (!arrastrando) {
            return;
        }
        double x = Math.max(0, Math.min(capa.getWidth(), e.getX()));
        double y = Math.max(0, Math.min(capa.getHeight(), e.getY()));
        guia.setX(Math.min(ix, x));
        guia.setY(Math.min(iy, y));
        guia.setWidth(Math.abs(x - ix));
        guia.setHeight(Math.abs(y - iy));
        e.consume();
    }

    private void soltar(MouseEvent e) {
        if (!arrastrando) {
            return;
        }
        arrastrando = false;
        guia.setVisible(false);
        capa.getChildren().remove(guia);
        double x = Math.max(0, Math.min(capa.getWidth(), e.getX()));
        double y = Math.max(0, Math.min(capa.getHeight(), e.getY()));
        if (Math.abs(x - ix) < 6 || Math.abs(y - iy) < 6) {
            return; // fue un clic, no un rectángulo
        }
        double[] a = aPuntos(Math.min(ix, x), Math.min(iy, y));
        double[] b = aPuntos(Math.max(ix, x), Math.max(iy, y));
        if (alRect != null) {
            alRect.accept(new double[] { a[0], a[1], b[0], b[1] });
        }
        e.consume();
    }

    /** Permite soltar archivos sobre el visor. */
    void alSoltarArchivos(Consumer<List<File>> recibir) {
        for (Node n : List.of(this, capa)) {
            n.setOnDragOver(e -> {
                if (e.getDragboard().hasFiles()) {
                    e.acceptTransferModes(TransferMode.COPY);
                    e.consume();
                }
            });
            n.setOnDragDropped(e -> {
                if (e.getDragboard().hasFiles()) {
                    List<File> f = List.copyOf(e.getDragboard().getFiles());
                    Platform.runLater(() -> recibir.accept(f));
                    e.setDropCompleted(true);
                    e.consume();
                }
            });
        }
    }

    // ================================================================ lista de hojas (miniaturas)
    /** La lista de hojas con miniatura, para ir a una hoja (como en las pantallas de origen). */
    static final class ListaHojas extends ListView<Integer> {
        private Motor.Previa previa;
        private final Map<Integer, Image> fotos = new HashMap<>();
        private final AtomicLong turno = new AtomicLong();
        /** Algo que se escribe debajo del número de cada hoja (por ejemplo "✎ 2"). */
        IntFunction<String> marca = i -> "";

        ListaHojas(Consumer<Integer> ir) {
            setPrefWidth(150);
            setMinWidth(120);
            setCellFactory(l -> new ListCell<>() {
                @Override
                protected void updateItem(Integer i, boolean vacio) {
                    super.updateItem(i, vacio);
                    if (vacio || i == null) {
                        setGraphic(null);
                        setText(null);
                        return;
                    }
                    ImageView iv = new ImageView(fotos.get(i));
                    iv.setPreserveRatio(true);
                    iv.setFitWidth(90);
                    iv.setFitHeight(110);
                    if (!fotos.containsKey(i)) {
                        pedir(i);
                    }
                    String m = marca.apply(i);
                    Label t = new Label("Hoja " + (i + 1) + (m == null || m.isEmpty() ? "" : "  " + m));
                    t.setStyle("-fx-font-weight: bold;");
                    VBox v = new VBox(3, iv, t);
                    v.setAlignment(Pos.CENTER);
                    setText(null);
                    setGraphic(v);
                }
            });
            getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
                if (b != null) {
                    ir.accept(b);
                }
            });
        }

        void poner(Motor.Previa p) {
            previa = p;
            turno.incrementAndGet();
            fotos.clear();
            getItems().clear();
            if (p != null) {
                for (int i = 0; i < p.hojas(); i++) {
                    getItems().add(i);
                }
            }
        }

        private void pedir(int i) {
            Motor.Previa p = previa;
            long t = turno.get();
            if (p == null) {
                return;
            }
            fotos.put(i, null);
            HILO.submit(() -> {
                try {
                    Image img = Ui.imagenFx(p.imagen(i, 110, null));
                    Platform.runLater(() -> {
                        if (turno.get() == t) {
                            fotos.put(i, img);
                            refresh();
                        }
                    });
                } catch (Exception e) {
                    // nada
                }
            });
        }

        void elegir(int i) {
            getSelectionModel().select(Integer.valueOf(i));
            scrollTo(Math.max(0, i - 1));
        }
    }

    /** Fila con un título en negrita y algo a la derecha. */
    static HBox fila(Node... n) {
        HBox h = new HBox(8, n);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }
}
