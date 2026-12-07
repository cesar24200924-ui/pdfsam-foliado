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
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Comparar dos PDF (por ejemplo dos versiones de una resolución), de forma visual: tarjetas de resumen, cuatro vistas
 * (lado a lado con colores, superponer, antes/después con deslizador y mapa de cambios), lista de cambios (clic para
 * ir), números/montos/fechas/RTN aparte, y el informe PDF o la lista en Excel.
 */
class CompararPanel extends BorderPane {
    private static final ExecutorService HILO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "comparar-hojas");
        t.setDaemon(true);
        return t;
    });
    private static final String ROJO = "#d32f2f", VERDE = "#2e7d32", NARANJA = "#e67e00", AZUL = "#1f6fd1";

    private File a, b;
    private String claveA, claveB;
    private Motor.Previa previaA, previaB;
    private Map<String, Object> datos;
    private String archivoDatos;
    private Map<String, Object> nombresTipo = Map.of(), nombresDato = Map.of();
    private List<Object> parejas = new ArrayList<>();
    private List<Object> cambios = new ArrayList<>();
    private int pareja;
    private int cambioActual = -1;

    private final Label lblA = new Label("Todavía no elige el PDF de antes."), lblB = new Label(
            "Todavía no elige el PDF de ahora.");
    private final Button btnComparar, btnInforme, btnExcel;
    private final CheckBox soloDatos = new CheckBox("Solo números, montos, fechas y RTN");
    private final CheckBox soloHojas = new CheckBox("Informe: solo hojas con cambios");
    private final HBox resumen = new HBox(6);
    private final ListView<Map<String, Object>> lista = new ListView<>();
    private final ToggleGroup vista = new ToggleGroup();
    private final Label lblCambio = new Label(""), lblHoja = new Label("");
    private final Slider deslizador = new Slider(0, 100, 50);
    private final StackPane visor = new StackPane();
    private final AtomicLong turno = new AtomicLong();
    private Image imgA, imgB;

    CompararPanel() {
        Ui.estilo(this);
        // ---------- arriba: los dos PDF
        VBox cajaA = caja("PDF de antes", lblA, ROJO, () -> elegir(true));
        VBox cajaB = caja("PDF de ahora", lblB, VERDE, () -> elegir(false));
        btnComparar = Ui.boton("Comparar", UniconsLine.EXCHANGE, this::comparar);
        btnComparar.getStyleClass().addAll("footer-button", "run-button");
        btnComparar.setDisable(true);
        btnComparar.setTooltip(HerramientaSimple.ayuda("Lee el texto de los dos PDF y busca qué cambió: palabras "
                + "quitadas, agregadas o cambiadas, y hojas nuevas o quitadas. No modifica nada."));
        btnInforme = Ui.boton("Guardar informe PDF", UniconsLine.SAVE, this::informe);
        btnInforme.setDisable(true);
        btnInforme.setTooltip(HerramientaSimple.ayuda("Un PDF con una portada de resumen, la lista de cambios y las "
                + "hojas lado a lado (rojo = antes, verde = ahora). Útil para archivarlo o mandarlo."));
        btnExcel = Ui.boton("Guardar Excel", UniconsLine.FILE_ALT, this::excel);
        btnExcel.setDisable(true);
        btnExcel.setTooltip(HerramientaSimple.ayuda("La lista de cambios en Excel: una fila por cambio, con la hoja, "
                + "qué decía antes y qué dice ahora."));
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-comparar"));
        HBox botones = new HBox(6, btnComparar, btnInforme, btnExcel, manual);
        botones.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(cajaA, Priority.ALWAYS);
        HBox.setHgrow(cajaB, Priority.ALWAYS);
        HBox fila = new HBox(8, cajaA, cajaB);
        VBox arriba = new VBox(6, fila, botones, resumen);
        arriba.setPadding(new Insets(8));
        setTop(arriba);

        // ---------- derecha: lista de cambios
        soloDatos.setTooltip(HerramientaSimple.ayuda("Muestra solo los cambios en números, montos, fechas y RTN (lo "
                + "más importante en una resolución)."));
        soloDatos.selectedProperty().addListener((o, x, y) -> llenarLista());
        soloHojas.setTooltip(HerramientaSimple.ayuda("En el informe PDF, pone solo las hojas que tienen cambios (más "
                + "corto)."));
        lista.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(Map<String, Object> c, boolean vacio) {
                super.updateItem(c, vacio);
                if (vacio || c == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                setText(null);
                setGraphic(tarjeta(c));
            }
        });
        lista.getSelectionModel().selectedItemProperty().addListener((o, x, c) -> {
            if (c != null) {
                irCambio((int) Json.entero(c.get("id"), 0));
            }
        });
        VBox.setVgrow(lista, Priority.ALWAYS);
        VBox der = new VBox(6, Controles.titulo("Lista de cambios"), soloDatos, lista, soloHojas);
        der.setPadding(new Insets(8));
        der.setPrefWidth(360);
        der.getStyleClass().addAll(Style.CONTAINER.css());
        setRight(der);

        // ---------- centro: el visor
        String[][] vistas = { { "lado", "Lado a lado", "Las dos hojas una al lado de la otra: en rojo lo que se quitó "
                + "o cambió (antes) y en verde lo nuevo (ahora)." },
                { "superponer", "Superponer", "Las dos hojas una encima de la otra, transparentes: lo que no "
                        + "coincide se ve doble." },
                { "deslizar", "Antes / después", "Mueva el deslizador: a la izquierda se ve la hoja de antes y a la "
                        + "derecha la de ahora." },
                { "mapa", "Mapa de cambios", "Todas las hojas de un vistazo: en color las que tienen cambios. Clic "
                        + "para ir." } };
        HBox barra = new HBox(6);
        for (String[] v : vistas) {
            ToggleButton t = new ToggleButton(v[1]);
            t.setUserData(v[0]);
            t.setToggleGroup(vista);
            t.setTooltip(HerramientaSimple.ayuda(v[2]));
            Ui.interruptor(t);
            barra.getChildren().add(t);
        }
        vista.getToggles().get(0).setSelected(true);
        vista.selectedToggleProperty().addListener((o, x, y) -> {
            if (y == null) {
                x.setSelected(true);
            } else {
                dibujar();
            }
        });
        Button antC = Ui.boton("Cambio anterior", UniconsLine.ANGLE_LEFT, () -> moverCambio(-1));
        Button sigC = Ui.boton("Cambio siguiente", UniconsLine.ANGLE_RIGHT, () -> moverCambio(1));
        lblCambio.setStyle("-fx-font-weight: bold;");
        barra.getChildren().addAll(new Region(), antC, sigC, lblCambio);
        barra.setAlignment(Pos.CENTER_LEFT);
        Button antH = Ui.boton("Hoja anterior", UniconsLine.ANGLE_LEFT, () -> moverHoja(-1));
        Button sigH = Ui.boton("Hoja siguiente", UniconsLine.ANGLE_RIGHT, () -> moverHoja(1));
        deslizador.setPrefWidth(200);
        deslizador.valueProperty().addListener((o, x, y) -> {
            if ("deslizar".equals(vistaActual())) {
                dibujar();
            }
        });
        HBox barra2 = new HBox(6, antH, sigH, lblHoja, deslizador);
        barra2.setAlignment(Pos.CENTER_LEFT);
        VBox cab = new VBox(6, barra, barra2);
        cab.setPadding(new Insets(6));
        visor.setStyle("-fx-background-color: rgba(127,127,127,0.14);");
        visor.setMinSize(200, 200);
        visor.widthProperty().addListener((o, x, y) -> dibujar());
        visor.heightProperty().addListener((o, x, y) -> dibujar());
        Label vacio = new Label("Elija los dos PDF (o arrástrelos aquí: el primero es el de antes) y toque "
                + "\"Comparar\".");
        vacio.setWrapText(true);
        vacio.setStyle("-fx-font-size: 1.15em;");
        visor.getChildren().add(vacio);
        BorderPane centro = new BorderPane(visor);
        centro.setTop(cab);
        centro.getStyleClass().addAll(Style.CONTAINER.css());
        setCenter(centro);
        BorderPane.setMargin(centro, new Insets(0, 6, 0, 0));
        for (Node n : List.of(visor, centro)) {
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
    }

    private VBox caja(String titulo, Label lbl, String color, Runnable elegir) {
        Label t = Controles.titulo(titulo);
        t.setStyle("-fx-font-weight: bold; -fx-text-fill: " + color + ";");
        lbl.setWrapText(true);
        Button b = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, elegir);
        VBox v = new VBox(4, t, lbl, b);
        v.setPadding(new Insets(8));
        v.setStyle("-fx-border-color: " + color + "; -fx-border-width: 0 0 0 4;");
        v.getStyleClass().addAll(Style.CONTAINER.css());
        return v;
    }

    // ------------------------------------------------------------ elegir
    private void elegir(boolean antes) {
        List<File> f = Ui.elegirPdfs(this, false);
        if (f != null && !f.isEmpty()) {
            poner(antes, f.get(0));
        }
    }

    void recibir(List<File> rutas) {
        List<File> pdfs = rutas.stream().filter(f -> f.isFile() && f.getName().toLowerCase().endsWith(".pdf")).toList();
        if (pdfs.isEmpty()) {
            Ui.aviso(this, "Eso no es un PDF.");
            return;
        }
        if (pdfs.size() >= 2) {
            poner(true, pdfs.get(0));
            poner(false, pdfs.get(1));
        } else {
            poner(a == null || b != null, pdfs.get(0));
        }
    }

    private void poner(boolean antes, File pdf) {
        String c = null;
        if (Motor.pideClave(pdf)) {
            c = Ui.pedirClave(this, pdf.getName(), null);
            if (c == null) {
                return;
            }
        }
        try {
            int n = Motor.contarHojas(pdf, c);
            String texto = "📄 " + pdf.getName() + "  ·  " + n + (n == 1 ? " hoja" : " hojas") + "  ·  "
                    + Dividir.textoPeso(pdf.length());
            if (antes) {
                a = pdf;
                claveA = c;
                lblA.setText(texto);
            } else {
                b = pdf;
                claveB = c;
                lblB.setText(texto);
            }
            btnComparar.setDisable(a == null || b == null);
        } catch (Exception e) {
            Ui.error(this, Ui.textoError(e));
        }
    }

    // ------------------------------------------------------------ comparar
    private void comparar() {
        if (a == null || b == null) {
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        File fa = a, fb = b;
        String ca = claveA, cb = claveB;
        Ui.enSegundoPlano(this, "Comparando", true, p -> {
            Object r;
            try (MotorExtra m = MotorExtra.abrir()) {
                r = m.llamar("ayudas.comparar", Json.mapa("ruta_a", fa.getAbsolutePath(), "ruta_b",
                        fb.getAbsolutePath(), "clave_a", ca, "clave_b", cb), p);
                m.terminar();
            }
            return new Object[] { r, new Motor.Previa(fa, ca), new Motor.Previa(fb, cb) };
        }, r -> mostrar(Json.comoMapa(r[0]), (Motor.Previa) r[1], (Motor.Previa) r[2]), e -> {
            if (!(e instanceof Dividir.Cancelado)) {
                Ui.error(this, Ui.textoError(e));
            }
        });
    }

    private void mostrar(Map<String, Object> r, Motor.Previa pa, Motor.Previa pb) {
        cerrarPrevias();
        previaA = pa;
        previaB = pb;
        datos = Json.comoMapa(r.get("datos"));
        archivoDatos = Json.texto(r.get("archivo"));
        nombresTipo = Json.comoMapa(r.get("nombres_tipo"));
        nombresDato = Json.comoMapa(r.get("nombres_dato"));
        parejas = Json.comoLista(datos.get("parejas"));
        cambios = Json.comoLista(datos.get("cambios"));
        btnInforme.setDisable(false);
        btnExcel.setDisable(false);
        armarResumen();
        llenarLista();
        if (!cambios.isEmpty()) {
            irCambio(0);
        } else {
            pareja = 0;
            cambioActual = -1;
            dibujar();
        }
    }

    private void cerrarPrevias() {
        for (Motor.Previa p : new Motor.Previa[] { previaA, previaB }) {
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
    }

    private void armarResumen() {
        resumen.getChildren().clear();
        Map<String, Object> r = Json.comoMapa(datos.get("resumen"));
        if (Json.si(r.get("iguales"))) {
            resumen.getChildren().add(tarjetaResumen("✓", "Los dos PDF tienen el mismo texto.", VERDE));
            return;
        }
        resumen.getChildren().addAll(tarjetaResumen(Json.texto(r.get("cambios")), "Cambios", AZUL),
                tarjetaResumen(Json.texto(r.get("hojas_con_cambios")) + " / " + parejas.size(), "Hojas con cambios",
                        AZUL),
                tarjetaResumen(Json.texto(r.get("quitadas")), "Palabras quitadas", ROJO),
                tarjetaResumen(Json.texto(r.get("agregadas")), "Palabras agregadas", VERDE),
                tarjetaResumen(Json.texto(r.get("datos")), "Números, montos y fechas", "#92400e"));
        if (Json.entero(r.get("hojas_agregadas"), 0) > 0 || Json.entero(r.get("hojas_quitadas"), 0) > 0) {
            resumen.getChildren().add(tarjetaResumen("+" + Json.texto(r.get("hojas_agregadas")) + " / −"
                    + Json.texto(r.get("hojas_quitadas")), "Hojas nuevas / quitadas", NARANJA));
        }
    }

    private static Node tarjetaResumen(String valor, String texto, String color) {
        Label v = new Label(valor);
        v.setStyle("-fx-font-size: 1.4em; -fx-font-weight: bold; -fx-text-fill: " + color + ";");
        Label t = new Label(texto);
        t.setOpacity(0.8);
        HBox h = new HBox(8, v, t);
        h.setAlignment(Pos.CENTER_LEFT);
        h.setPadding(new Insets(4, 12, 4, 10));
        h.setStyle("-fx-border-color: " + color + "; -fx-border-width: 0 0 0 4; -fx-background-color: "
                + "rgba(127,127,127,0.08);");
        return h;
    }

    private String colorTipo(String tipo) {
        return switch (tipo) {
            case "quitado", "hoja_quitada" -> ROJO;
            case "agregado", "hoja_agregada" -> VERDE;
            default -> NARANJA;
        };
    }

    private Node tarjeta(Map<String, Object> c) {
        String tipo = Json.texto(c.get("tipo"));
        Label t = new Label(Json.texto(nombresTipo.getOrDefault(tipo, tipo)));
        t.setStyle("-fx-font-weight: bold; -fx-text-fill: white; -fx-background-color: " + colorTipo(tipo)
                + "; -fx-padding: 1 6 1 6; -fx-background-radius: 3;");
        HBox cab = new HBox(6, t);
        Object dato = c.get("dato");
        if (dato != null) {
            Label d = new Label(Json.texto(nombresDato.getOrDefault(Json.texto(dato), dato)));
            d.setStyle("-fx-font-weight: bold; -fx-text-fill: #92400e; -fx-background-color: #fde68a; -fx-padding: 1 6"
                    + " 1 6; -fx-background-radius: 3;");
            cab.getChildren().add(d);
        }
        Label hojas = new Label(textoHojas(c));
        hojas.setOpacity(0.75);
        cab.getChildren().add(hojas);
        VBox v = new VBox(3, cab);
        String antes = Json.texto(c.get("antes")), despues = Json.texto(c.get("despues"));
        if (!antes.isEmpty()) {
            Label l = new Label("Antes: " + antes);
            l.setWrapText(true);
            l.setMaxWidth(300);
            l.setStyle("-fx-text-fill: " + ROJO + ";");
            v.getChildren().add(l);
        }
        if (!despues.isEmpty()) {
            Label l = new Label("Ahora: " + despues);
            l.setWrapText(true);
            l.setMaxWidth(300);
            l.setStyle("-fx-text-fill: " + VERDE + ";");
            v.getChildren().add(l);
        }
        return v;
    }

    private static String textoHojas(Map<String, Object> c) {
        Object ha = c.get("hoja_a"), hb = c.get("hoja_b");
        String a = ha == null ? "—" : String.valueOf(Json.entero(ha, 0) + 1);
        String b = hb == null ? "—" : String.valueOf(Json.entero(hb, 0) + 1);
        return a.equals(b) ? "hoja " + a : "hoja " + a + " → " + b;
    }

    private void llenarLista() {
        List<Map<String, Object>> l = new ArrayList<>();
        for (Object o : cambios) {
            Map<String, Object> c = Json.comoMapa(o);
            if (!soloDatos.isSelected() || c.get("dato") != null) {
                l.add(c);
            }
            if (l.size() >= 400) {
                break;
            }
        }
        lista.getItems().setAll(l);
    }

    // ------------------------------------------------------------ navegar
    private void irCambio(int id) {
        if (id < 0 || id >= cambios.size()) {
            return;
        }
        cambioActual = id;
        pareja = (int) Json.entero(Json.comoMapa(cambios.get(id)).get("pareja"), 0);
        lblCambio.setText("Cambio " + (id + 1) + " de " + cambios.size());
        dibujar();
    }

    private void moverCambio(int paso) {
        if (cambios.isEmpty()) {
            return;
        }
        int n = cambioActual < 0 ? 0 : Math.max(0, Math.min(cambios.size() - 1, cambioActual + paso));
        irCambio(n);
        for (int k = 0; k < lista.getItems().size(); k++) {
            if (Json.entero(lista.getItems().get(k).get("id"), -1) == n) {
                lista.scrollTo(Math.max(0, k - 2));
                break;
            }
        }
    }

    private void moverHoja(int paso) {
        if (parejas.isEmpty()) {
            return;
        }
        pareja = Math.max(0, Math.min(parejas.size() - 1, pareja + paso));
        dibujar();
    }

    private String vistaActual() {
        return vista.getSelectedToggle() == null ? "lado" : String.valueOf(vista.getSelectedToggle().getUserData());
    }

    // ------------------------------------------------------------ dibujar
    private Integer hoja(boolean deA) {
        if (pareja >= parejas.size()) {
            return null;
        }
        List<Object> p = Json.comoLista(parejas.get(pareja));
        Object v = p.get(deA ? 0 : 1);
        return v == null ? null : (int) Json.entero(v, 0);
    }

    private void dibujar() {
        if (datos == null || previaA == null) {
            return;
        }
        Integer ia = hoja(true), ib = hoja(false);
        lblHoja.setText("Hoja " + (ia == null ? "—" : ia + 1) + " (antes)  ·  " + (ib == null ? "—" : ib + 1)
                + " (ahora)  ·  pareja " + (pareja + 1) + " de " + parejas.size());
        deslizador.setVisible("deslizar".equals(vistaActual()));
        if ("mapa".equals(vistaActual())) {
            dibujarMapa();
            return;
        }
        double w = Math.max(100, visor.getWidth() - 20), h = Math.max(100, visor.getHeight() - 20);
        long t = turno.incrementAndGet();
        int px = (int) Math.min(1600, ("lado".equals(vistaActual()) ? w / 2 : w) * 1.3);
        Motor.Previa pa = previaA, pb = previaB;
        HILO.submit(() -> {
            try {
                Image x = ia == null ? null : Ui.imagenFx(pa.imagen(ia, px, null));
                Image y = ib == null ? null : Ui.imagenFx(pb.imagen(ib, px, null));
                Platform.runLater(() -> {
                    if (turno.get() == t) {
                        imgA = x;
                        imgB = y;
                        componer(ia, ib, w, h);
                    }
                });
            } catch (Exception e) {
                // nada
            }
        });
    }

    /** Una hoja con sus marcas encima (rojo o verde), escalada para caber en an x al. */
    private Pane hojaConMarcas(Image img, Motor.Previa p, Integer indice, boolean deA, double an, double al,
            double opacidad) {
        Pane capa = new Pane();
        if (img == null || indice == null) {
            Label l = new Label(deA ? "(esta hoja no está en el PDF de antes)" : "(esta hoja no está en el PDF de "
                    + "ahora)");
            l.setStyle("-fx-text-fill: " + (deA ? ROJO : VERDE) + "; -fx-font-weight: bold;");
            StackPane s = new StackPane(l);
            s.setPrefSize(an, al);
            capa.getChildren().add(s);
            return capa;
        }
        float[] t = p.tamano(indice);
        double esc = Math.min(an / t[0], al / t[1]);
        ImageView iv = new ImageView(img);
        iv.setFitWidth(t[0] * esc);
        iv.setFitHeight(t[1] * esc);
        iv.setOpacity(opacidad);
        capa.getChildren().add(iv);
        capa.setPrefSize(t[0] * esc, t[1] * esc);
        capa.setMaxSize(t[0] * esc, t[1] * esc);
        String clave = deA ? "cajas_a" : "cajas_b";
        String color = deA ? ROJO : VERDE;
        for (Object o : cambios) {
            Map<String, Object> c = Json.comoMapa(o);
            List<Object> cajas = Json.comoLista(Json.comoMapa(c.get(clave)).get(String.valueOf(indice)));
            boolean actual = Json.entero(c.get("id"), -1) == cambioActual;
            boolean esDato = c.get("dato") != null;
            for (Object q : cajas) {
                List<Object> r = Json.comoLista(q);
                if (r.size() < 4) {
                    continue;
                }
                double x0 = Json.numero(r.get(0), 0) * esc, y0 = Json.numero(r.get(1), 0) * esc;
                double x1 = Json.numero(r.get(2), 0) * esc, y1 = Json.numero(r.get(3), 0) * esc;
                Rectangle m = new Rectangle(x0 - 1, y0 - 1, x1 - x0 + 2, y1 - y0 + 2);
                Color c1 = Color.web(esDato ? "#f59e0b" : color);
                m.setFill(Color.color(c1.getRed(), c1.getGreen(), c1.getBlue(), 0.25));
                m.setStroke(actual ? Color.web("#1f6fd1") : c1);
                m.setStrokeWidth(actual ? 3 : 1.5);
                m.setMouseTransparent(true);
                capa.getChildren().add(m);
            }
        }
        return capa;
    }

    private void componer(Integer ia, Integer ib, double w, double h) {
        visor.getChildren().clear();
        String v = vistaActual();
        if ("lado".equals(v)) {
            Pane pa = hojaConMarcas(imgA, previaA, ia, true, w / 2 - 10, h, 1);
            Pane pb = hojaConMarcas(imgB, previaB, ib, false, w / 2 - 10, h, 1);
            HBox fila = new HBox(14, pa, pb);
            fila.setAlignment(Pos.CENTER);
            visor.getChildren().add(fila);
        } else if ("superponer".equals(v)) {
            Pane pa = hojaConMarcas(imgA, previaA, ia, true, w, h, 0.5);
            Pane pb = hojaConMarcas(imgB, previaB, ib, false, w, h, 0.5);
            StackPane s = new StackPane(pa, pb);
            visor.getChildren().add(s);
        } else {
            Pane pa = hojaConMarcas(imgA, previaA, ia, true, w, h, 1);
            Pane pb = hojaConMarcas(imgB, previaB, ib, false, w, h, 1);
            double f = deslizador.getValue() / 100.0;
            Rectangle clip = new Rectangle();
            clip.widthProperty().bind(pb.widthProperty().multiply(1 - f));
            clip.heightProperty().bind(pb.heightProperty());
            clip.xProperty().bind(pb.widthProperty().multiply(f));
            pb.setClip(clip);
            StackPane s = new StackPane(pa, pb);
            visor.getChildren().add(s);
        }
    }

    private void dibujarMapa() {
        visor.getChildren().clear();
        Map<String, Object> porPareja = Json.comoMapa(datos.get("por_pareja"));
        FlowPane mapa = new FlowPane(6, 6);
        mapa.setPadding(new Insets(10));
        for (int k = 0; k < parejas.size(); k++) {
            long n = Json.entero(porPareja.get(String.valueOf(k)), 0);
            List<Object> p = Json.comoLista(parejas.get(k));
            String color = p.get(0) == null ? VERDE : p.get(1) == null ? ROJO : n > 0 ? NARANJA : "#9e9e9e";
            Label q = new Label((k + 1) + (n > 0 ? "\n" + n + (n == 1 ? " cambio" : " cambios") : ""));
            q.setMinSize(70, 52);
            q.setStyle("-fx-alignment: center; -fx-text-alignment: center; -fx-border-color: " + color
                    + "; -fx-border-width: " + (k == pareja ? 3 : 2) + "; -fx-background-color: "
                    + (n > 0 ? "rgba(230,126,0,0.15)" : "white") + "; -fx-text-fill: " + color
                    + "; -fx-font-weight: bold; -fx-background-radius: 4; -fx-border-radius: 4;");
            int kk = k;
            q.setTooltip(new Tooltip("Pareja " + (k + 1) + ": hoja " + (p.get(0) == null ? "—" :
                    Json.entero(p.get(0), 0) + 1) + " de antes, hoja " + (p.get(1) == null ? "—" :
                    Json.entero(p.get(1), 0) + 1) + " de ahora. Clic para verla lado a lado."));
            q.setOnMouseClicked(e -> {
                pareja = kk;
                vista.getToggles().get(0).setSelected(true);
            });
            mapa.getChildren().add(q);
        }
        ScrollPane s = new ScrollPane(mapa);
        s.setFitToWidth(true);
        visor.getChildren().add(s);
    }

    // ------------------------------------------------------------ guardar
    private void informe() {
        File salida = Ui.guardarComo(this, Ui.sugerir(b, "comparacion"), "PDF", ".pdf", "Guardar el informe");
        if (salida == null) {
            return;
        }
        String ar = archivoDatos;
        String ca = claveA, cb = claveB;
        boolean solo = soloHojas.isSelected();
        Ui.enSegundoPlano(this, "Armando el informe", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar("ayudas.informe_comparacion", Json.mapa("archivo", ar, "salida", salida.getAbsolutePath(),
                        "clave_a", ca, "clave_b", cb, "solo_cambios", solo), p);
                m.terminar();
            }
            return salida;
        }, r -> Ui.terminado(this, r, "Informe guardado", null), e -> Ui.error(this, Ui.textoError(e)));
    }

    private void excel() {
        File salida = Ui.guardarComo(this, new File(b.getAbsoluteFile().getParentFile(),
                Motor.sinExtension(b.getName()) + "_comparacion.xlsx"), "Excel", ".xlsx", "Guardar la lista en Excel");
        if (salida == null) {
            return;
        }
        String ar = archivoDatos;
        Ui.enSegundoPlano(this, "Guardando", false, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar("ayudas.excel_comparacion", Json.mapa("archivo", ar, "salida", salida.getAbsolutePath()), p);
                m.terminar();
            }
            return salida;
        }, r -> Ui.terminado(this, r, "Excel guardado", null), e -> Ui.error(this, Ui.textoError(e)));
    }

    // ------------------------------------------------------------ para las pruebas
    void compararParaPrueba(File antes, File ahora) {
        poner(true, antes);
        poner(false, ahora);
        comparar();
    }

    int cambiosParaPrueba() {
        return datos == null ? -1 : cambios.size();
    }
}
