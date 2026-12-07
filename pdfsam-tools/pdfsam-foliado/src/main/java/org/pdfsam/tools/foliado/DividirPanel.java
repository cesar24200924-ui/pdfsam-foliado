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
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Pane;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;
import org.pdfsam.ui.components.support.Views;
import org.sejda.sambox.pdmodel.PDDocument;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dividir por MB: parte un PDF en archivos que no pasen de los MB que se pidan, todos
 * juntos en un ZIP ("balanza partes.zip" con "balanza parte 1.pdf", "balanza parte 2.pdf"…).
 * <p>
 * De fábrica es "divide y listo": no calcula nada hasta que se le da al botón. Si se marca "Ver las partes con
 * colores", calcula el plan apenas se cambia algo y lo muestra hoja por hoja (cada color es un archivo); ese mismo
 * plan se usa al guardar, así lo que se ve es lo que sale.
 */
class DividirPanel extends BorderPane {
    /** Fondos suaves (cuadritos del mapa) y colores fuertes (letras de la lista): uno por parte. */
    static final String[] FONDOS = { "#ffd3d3", "#cfe8ff", "#d4f2cc", "#fff0b8", "#e6d6ff", "#ffdcbc", "#c6efea",
            "#f9d3ea", "#dfe5ee", "#eef4bf" };
    static final String[] FUERTES = { "#c62828", "#1565c0", "#2e7d32", "#a87900", "#6a1b9a", "#d35400", "#00796b",
            "#ad1457", "#455a64", "#7c7a00" };
    private static final String[] RAPIDOS = { "2", "5", "10", "15", "20", "25" };

    private static final ExecutorService HILO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "dividir-calculo");
        t.setDaemon(true);
        return t;
    });

    private File archivo;
    private String clave;

    private final TextField mb = Ui.campo(Config.texto("dividir.mb", "10"));
    private final ToggleGroup pesada = new ToggleGroup();
    private final RadioButton pesadaSola = new RadioButton("Dejarla sola en su parte");
    private final RadioButton pesadaAvisar = new RadioButton("Avisarme antes de dividir");
    private final CheckBox comprimir = new CheckBox("Comprimir antes de dividir");
    private final ToggleGroup nivel = new ToggleGroup();
    private final List<RadioButton> niveles = new ArrayList<>();
    private final TextField nombre = Ui.campo("");
    private final Label ejemplo = Controles.nota("");
    private final CheckBox verPartes = new CheckBox("Ver las partes con colores antes de guardar");
    private final Label lblArchivo = new Label("");
    private final Label lblResumen = new Label("");
    /** El avance mientras calcula: una sola línea verde con su barrita. */
    private final ProgressBar barraAvance = new ProgressBar(0);
    private final Label lblAvance = new Label("");
    private final HBox filaAvance = new HBox(8, barraAvance, lblAvance);
    /** Aviso de que comprimir casi no va a bajar el peso (PDF que ya es liviano por hoja). */
    private final Label avisoComprimir = Controles.nota("");
    private int hojasArchivo;
    private final Button btnDividir;
    private final VistaPrevia vista;

    // ----- vista previa de las partes (apagada de fábrica)
    private final VBox cajaPartes;
    private final ListView<Integer> listaPartes = new ListView<>();
    private final FlowPane mapa = new FlowPane(3, 3);
    /** Con PDF gigantes (más de 2.000 hojas) en vez de un cuadrito por hoja va una barra de colores. */
    static final int HOJAS_CUADRITOS = 2000;
    private final Pane barraColores = new Pane() {
        @Override
        protected void layoutChildren() {
            if (plan == null || plan.hojas() == 0) {
                return;
            }
            double ancho = getWidth(), alto = getHeight();
            int desde = 0;
            for (int k = 0; k < getChildren().size() && k < plan.cantidad(); k++) {
                int n = plan.partes().get(k).size();
                double x0 = Math.floor(ancho * desde / plan.hojas());
                double x1 = Math.floor(ancho * (desde + n) / plan.hojas());
                getChildren().get(k).resizeRelocate(x0, 0, Math.max(2, x1 - x0), alto);
                desde += n;
            }
        }
    };
    private final Label notaPartes = Controles.nota("");
    private final ScrollPane scrollMapa = new ScrollPane(mapa);
    private final VBox cajaBarra = new VBox(4);
    private final List<Label> cuadritos = new ArrayList<>();
    private final PauseTransition espera = new PauseTransition(Duration.millis(600));
    private final AtomicLong turno = new AtomicLong();

    /** El último plan calculado y con qué se calculó (para no repetirlo al guardar si nada cambió). */
    private Dividir.Plan plan;
    private File planArchivo;
    private long planLimite;
    private Dividir.Nivel planNivel;
    /** PDF ya comprimidos para la vista previa: archivo|fecha|nivel -> el comprimido (o el original si no conviene). */
    private final Map<String, File> comprimidos = new ConcurrentHashMap<>();

    DividirPanel() {
        Ui.estilo(this);

        // ---------- 1. archivo
        Button elegir = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        elegir.setMaxWidth(Double.MAX_VALUE);
        elegir.setTooltip(ayuda("Busca en su computadora el PDF que quiere partir en pedazos más livianos. "
                + "También puede arrastrar el PDF directamente a la parte de la derecha."));
        lblArchivo.setWrapText(true);
        lblArchivo.setStyle("-fx-font-weight: bold;");
        VBox pArchivo = Controles.bloque(elegir, lblArchivo,
                Controles.nota("También puede arrastrar el PDF a la vista previa. Se divide un PDF a la vez."));

        // ---------- 2. peso máximo
        mb.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().matches("\\d{0,5}([.,]\\d{0,2})?")
                ? c : null));
        mb.setPrefColumnCount(6);
        mb.setMaxWidth(110);
        mb.setStyle("-fx-font-size: 1.2em; -fx-font-weight: bold;");
        mb.setTooltip(ayuda("El peso MÁXIMO que puede tener cada parte, en megas (MB). Ninguna parte va a pasar de "
                + "este peso (salvo una hoja que sola ya pese más: vea abajo).\n\nEjemplos: 10 para mandarlo por "
                + "correo (muchos correos aceptan hasta 10, 20 o 25 MB), 5 para un portal que pide archivos "
                + "pequeños. Se puede con decimales: 9,5 o 9.5."));
        Label unidad = new Label("MB");
        unidad.setStyle("-fx-font-weight: bold;");
        HBox filaMb = new HBox(8, mb, unidad);
        filaMb.setAlignment(Pos.CENTER_LEFT);
        GridPane rapidos = new GridPane();
        rapidos.setHgap(4);
        rapidos.setVgap(4);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(33.3);
            rapidos.getColumnConstraints().add(c);
        }
        for (int i = 0; i < RAPIDOS.length; i++) {
            String v = RAPIDOS[i];
            Button b = Ui.boton(v + " MB", () -> mb.setText(v));
            b.setMaxWidth(Double.MAX_VALUE);
            b.setTooltip(ayuda("Pone " + v + " MB como peso máximo de cada parte con un solo clic."
                    + ("25".equals(v) ? "\n\n25 MB es el límite de los adjuntos de Gmail." :
                    "20".equals(v) ? "\n\n20 MB es el límite de los adjuntos de Outlook / Hotmail." :
                            "10".equals(v) ? "\n\n10 MB es un límite común de correos y portales." : "")));
            rapidos.add(b, i % 3, i / 3);
        }
        pesadaSola.setToggleGroup(pesada);
        pesadaAvisar.setToggleGroup(pesada);
        (("avisar".equals(Config.texto("dividir.pesada", "sola"))) ? pesadaAvisar : pesadaSola).setSelected(true);
        pesadaSola.setTooltip(ayuda("Si hay una hoja que por sí sola ya pesa más que el límite (por ejemplo una "
                + "foto escaneada muy grande), esa hoja va sola en su propia parte, sin avisar. Esa parte es la "
                + "única que puede pasarse del límite, porque una hoja no se puede partir.\n\nSi quiere que pese "
                + "menos, marque \"Comprimir antes de dividir\"."));
        pesadaAvisar.setTooltip(ayuda("Igual que la otra opción, pero ANTES de guardar le muestra qué hojas pesan "
                + "más que el límite y le pregunta si sigue. Así puede cancelar y probar con \"Comprimir antes de "
                + "dividir\" o con un límite más grande."));
        VBox pPeso = Controles.bloque(Controles.titulo("Peso máximo de cada parte"), filaMb, rapidos,
                Controles.nota("Cada parte queda lo más llena posible sin pasar este peso. Al guardar se revisa el "
                        + "peso REAL de cada parte en el disco; si alguna se pasa, sus últimas hojas se pasan a la "
                        + "parte siguiente."),
                Controles.titulo("Si una sola hoja pesa más que el límite"), pesadaSola, pesadaAvisar);

        // ---------- 3. comprimir
        comprimir.setSelected(false); // de fábrica apagado: las partes quedan con la calidad original
        comprimir.setTooltip(ayuda("APAGADO (así viene): las partes quedan con la misma calidad del original; "
                + "no se toca nada.\n\nENCENDIDO: antes de dividir, las imágenes grandes del PDF (escaneos, fotos) "
                + "se achican y se guardan como JPG. Así el PDF pesa menos y salen MENOS partes, pero las imágenes "
                + "pierden algo de calidad. El texto y las letras no se tocan.\n\nCada imagen se comprime UNA sola "
                + "vez aunque se use en cientos de hojas. Si comprimir no lo hace más liviano, se divide el "
                + "original."));
        String guardado = Config.texto("dividir.nivel", "MEDIA");
        HBox filaNivel = new HBox(12);
        for (Dividir.Nivel n : Dividir.Nivel.values()) {
            RadioButton r = new RadioButton(n.texto);
            r.setUserData(n);
            r.setToggleGroup(nivel);
            r.setSelected(n.name().equalsIgnoreCase(guardado));
            r.setDisable(true);
            r.setTooltip(ayuda(switch (n) {
                case BAJA -> "Comprime POCO: las imágenes casi no cambian (se ven igual de bien). Baja algo el "
                        + "peso. Úsela si la calidad es lo más importante.";
                case MEDIA -> "Lo normal: las imágenes se siguen leyendo bien y el peso baja bastante. Es la "
                        + "recomendada.";
                case ALTA -> "Comprime MUCHO: el peso baja lo más posible, pero las imágenes se ven más borrosas. "
                        + "Úsela si el límite es muy chico y lo importante es que entre.";
            }));
            niveles.add(r);
            filaNivel.getChildren().add(r);
        }
        if (nivel.getSelectedToggle() == null) {
            niveles.get(1).setSelected(true);
        }
        avisoComprimir.setStyle("-fx-text-fill: #b35900; -fx-font-weight: bold;");
        avisoComprimir.setMinHeight(Region.USE_PREF_SIZE);
        avisoComprimir.setVisible(false);
        avisoComprimir.setManaged(false);
        VBox pComprimir = Controles.bloque(comprimir, filaNivel, avisoComprimir, Controles.nota(
                "Apagado = las partes quedan con la calidad original. Encendido = salen menos partes, pero las "
                        + "imágenes pierden algo de calidad."));

        // ---------- 4. nombre
        nombre.setTooltip(ayuda("El nombre con que salen las partes. Se le agrega \"parte 1\", \"parte 2\"… "
                + "respetando cómo está escrito: si el nombre está todo en MAYÚSCULAS sale \"PARTE 1\", si está todo "
                + "en minúsculas sale \"parte 1\", y si está mezclado sale \"Parte 1\".\n\nEl ZIP se llama igual con "
                + "la palabra \"partes\" (por ejemplo \"balanza partes.zip\")."));
        ejemplo.setStyle("-fx-font-size: 0.92em;");
        nombre.textProperty().addListener((o, a, b) -> mostrarEjemplo());
        VBox pNombre = Controles.bloque(nombre, ejemplo);

        // ---------- 5. vista previa de las partes
        verPartes.setSelected(false); // de fábrica apagada (así es "divide y listo")
        verPartes.setTooltip(ayuda("APAGADO (así viene): no se calcula nada antes; usted le da a \"Dividir y "
                + "guardar\" y listo.\n\nENCENDIDO: apenas elige el PDF o cambia el peso, el programa calcula "
                + "cuántas partes van a salir y se las muestra con colores, hoja por hoja (cada color es un "
                + "archivo distinto), con lo que pesará cada parte. Le da clic a una parte o a un cuadrito y ve "
                + "esa hoja. Con PDF muy grandes el cálculo tarda un poco."));
        VBox pVer = Controles.bloque(verPartes, Controles.nota(
                "De fábrica viene apagado. Lo que se ve con colores es exactamente lo que se guarda."));

        VBox opciones = new VBox(Style.DEFAULT_SPACING);
        opciones.getChildren().addAll(Views.titledPane("1. PDF a dividir", pArchivo),
                Views.titledPane("2. Peso máximo", pPeso), Views.titledPane("3. Comprimir (opcional)", pComprimir),
                Views.titledPane("4. Nombre de las partes", pNombre),
                Views.titledPane("5. Vista previa de las partes", pVer));
        for (Node n : opciones.getChildren()) {
            ((TitledPane) n).setMaxWidth(Double.MAX_VALUE);
        }
        opciones.setPadding(new Insets(4, 8, 8, 4));
        ScrollPane scroll = new ScrollPane(opciones);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        lblResumen.setWrapText(true);
        lblResumen.setStyle("-fx-font-weight: bold;");
        lblResumen.setMinHeight(Region.USE_PREF_SIZE); // que no se corte con "…" (crece hacia arriba)
        btnDividir = Ui.boton("Dividir y guardar", UniconsLine.ARCHIVE, this::dividir);
        btnDividir.getStyleClass().addAll("footer-button", "run-button");
        btnDividir.setMaxWidth(Double.MAX_VALUE);
        btnDividir.setDisable(true);
        btnDividir.setTooltip(ayuda("Le pregunta dónde guardar el ZIP y ahí arma todas las partes. El PDF "
                + "original no se toca. Si se arrepiente a medio camino, con \"Cancelar\" no queda nada a medias."));
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "dividir"));
        manual.setMaxWidth(Double.MAX_VALUE);
        manual.setTooltip(ayuda("Abre el manual en la parte de \"Dividir por MB\", con el paso a paso y las "
                + "preguntas frecuentes."));
        barraAvance.setPrefWidth(90);
        barraAvance.setMinWidth(90);
        barraAvance.setPrefHeight(14);
        barraAvance.setStyle("-fx-accent: #2e9e44;");
        lblAvance.setStyle("-fx-text-fill: #2e9e44; -fx-font-weight: bold;");
        lblAvance.setMinWidth(0);
        lblAvance.setTextOverrun(javafx.scene.control.OverrunStyle.CENTER_ELLIPSIS);
        HBox.setHgrow(lblAvance, Priority.ALWAYS);
        lblAvance.setMaxWidth(Double.MAX_VALUE);
        filaAvance.setAlignment(Pos.CENTER_LEFT);
        filaAvance.setPadding(new Insets(4, 8, 4, 8));
        filaAvance.setStyle("-fx-background-color: rgba(46,158,68,0.12); -fx-background-radius: 6;");
        mostrarAvance(false);
        VBox abajo = new VBox(6, filaAvance, lblResumen, btnDividir, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(scroll, abajo);
        izq.setPrefWidth(420);
        izq.setMinWidth(340);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        // ---------- derecha: el PDF y (si se pide) las partes con colores
        vista = new VistaPrevia("Arrastre aquí el PDF a dividir",
                "Elija el PDF y los MB máximos de cada parte. Si quiere ver antes cómo quedan las partes con colores, "
                        + "marque \"Ver las partes con colores\".",
                List.of(Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir)), this::recibir);
        vista.lblAyuda.setText("Vista previa del PDF (todavía no se guarda nada).");
        vista.alCambiarHoja(this::rotular);

        listaPartes.setPrefWidth(330);
        listaPartes.setMinWidth(250);
        listaPartes.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(Integer k, boolean vacio) {
                super.updateItem(k, vacio);
                if (vacio || k == null || plan == null || k >= plan.cantidad()) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                List<Integer> hojas = plan.partes().get(k);
                Rectangle r = new Rectangle(14, 14, Color.web(FONDOS[k % FONDOS.length]));
                r.setStroke(Color.web(FUERTES[k % FUERTES.length]));
                r.setStrokeWidth(2);
                Label t = new Label("Parte " + (k + 1) + "  ·  " + textoHojas(hojas) + "  ·  ≈ "
                        + Dividir.textoPeso(plan.pesos().get(k))
                        + (hojas.size() == 1 && plan.pesadas().contains(hojas.get(0)) ? "  ⚠" : ""));
                t.setStyle("-fx-text-fill: " + FUERTES[k % FUERTES.length] + "; -fx-font-weight: bold;");
                HBox h = new HBox(8, r, t);
                h.setAlignment(Pos.CENTER_LEFT);
                h.setPadding(new Insets(2, 8, 2, 6));
                h.setStyle("-fx-background-color: " + FONDOS[k % FONDOS.length] + "; -fx-background-radius: 4;");
                setText(null);
                setGraphic(h);
            }
        });
        listaPartes.getSelectionModel().selectedItemProperty().addListener((o, a, k) -> {
            if (k != null && plan != null && k < plan.cantidad()) {
                vista.irA(plan.partes().get(k).get(0));
            }
        });
        listaPartes.setTooltip(ayuda("Cada renglón es un archivo que va a salir dentro del ZIP: qué hojas lleva y "
                + "cuánto se calcula que pesa. Dele clic para ver su primera hoja."));
        scrollMapa.setFitToWidth(true);
        scrollMapa.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        mapa.setPadding(new Insets(4));
        HBox.setHgrow(scrollMapa, Priority.ALWAYS);
        barraColores.setPrefHeight(46);
        barraColores.setMinHeight(46);
        barraColores.setStyle("-fx-border-color: #888888; -fx-border-width: 1;");
        Label notaBarra = Controles.nota("La barra es el PDF completo, de la hoja 1 (izquierda) a la última "
                + "(derecha). Cada color es una parte; lo ancho de cada color es cuántas hojas lleva. Pase el mouse "
                + "para ver sus hojas y dele clic para ver su primera hoja.");
        notaBarra.setMinHeight(Region.USE_PREF_SIZE);
        cajaBarra.getChildren().addAll(barraColores, notaBarra);
        cajaBarra.setPadding(new Insets(6, 4, 4, 4));
        HBox.setHgrow(cajaBarra, Priority.ALWAYS);
        cajaBarra.setVisible(false);
        cajaBarra.setManaged(false);
        HBox fila = new HBox(8, listaPartes, scrollMapa, cajaBarra);
        VBox.setVgrow(fila, Priority.ALWAYS);
        Label tituloPartes = Controles.titulo("Cómo quedan las partes — cada color es un archivo distinto");
        notaPartes.setText(NOTA_CUADRITOS);
        notaPartes.setMinHeight(Region.USE_PREF_SIZE);
        tituloPartes.setMinHeight(Region.USE_PREF_SIZE);
        cajaPartes = new VBox(4, tituloPartes, notaPartes, fila);
        cajaPartes.setPadding(new Insets(6, 8, 8, 8));
        cajaPartes.setPrefHeight(250);
        cajaPartes.setMinHeight(200);
        cajaPartes.getStyleClass().addAll(Style.CONTAINER.css());
        mostrarCajaPartes(false);

        BorderPane derecha = new BorderPane(vista);
        derecha.setBottom(cajaPartes);
        setCenter(derecha);
        BorderPane.setMargin(derecha, new Insets(0, 0, 0, 4));

        // ---------- cambios
        espera.setOnFinished(e -> calcular());
        mb.textProperty().addListener((o, a, b) -> {
            olvidarPlan();
            if (verPartes.isSelected()) {
                lblResumen.setText("Esperando que termine de escribir…");
                espera.playFromStart();
            }
        });
        comprimir.selectedProperty().addListener((o, a, b) -> {
            niveles.forEach(r -> r.setDisable(!b));
            revisarComprimir();
            if (!b) {
                turno.incrementAndGet(); // si estaba comprimiendo para la vista previa, se detiene ya
                mostrarAvance(false);
            }
            alCambiarOpcion();
        });
        nivel.selectedToggleProperty().addListener((o, a, b) -> {
            if (comprimir.isSelected()) {
                alCambiarOpcion();
            }
        });
        verPartes.selectedProperty().addListener((o, a, b) -> {
            mostrarCajaPartes(b);
            if (b) {
                calcular();
            } else {
                turno.incrementAndGet(); // si estaba calculando, se deja
                mostrarAvance(false);
                lblResumen.setText(archivo == null ? "" : "Las partes se calculan al darle a \"Dividir y guardar\".");
            }
        });
        mostrarEjemplo();
    }

    private static final String NOTA_CUADRITOS = "Cada cuadrito es una hoja (con su número), del color de su "
            + "parte. ⚠ con borde naranja = hoja que sola pesa más que el límite. Dele clic a un cuadrito o a una "
            + "parte para ver esa hoja.";

    /** Muestra u oculta la línea verde de avance. */
    private void mostrarAvance(boolean si) {
        filaAvance.setVisible(si);
        filaAvance.setManaged(si);
        if (!si) {
            barraAvance.setProgress(0);
            lblAvance.setText("");
        }
    }

    /** Pone el avance en la línea verde: "21 %  ·  Calculando las partes · hoja 4.500 de 21.787". */
    private void ponerAvance(double fraccion, String texto) {
        mostrarAvance(true);
        if (fraccion < 0) {
            barraAvance.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        } else {
            barraAvance.setProgress(Math.min(1, fraccion));
        }
        String pct = fraccion >= 0 ? Math.round(Math.min(1, fraccion) * 100) + " %  ·  " : "";
        lblAvance.setText(pct + texto);
        Tooltip t = lblAvance.getTooltip();
        if (t == null) {
            lblAvance.setTooltip(ayuda(pct + texto));
        } else {
            t.setText(pct + texto);
        }
    }

    /** Revisa si comprimir vale la pena con este PDF y, si no, lo avisa debajo de la casilla. */
    private void revisarComprimir() {
        boolean avisar = false;
        if (archivo != null && hojasArchivo > 0 && comprimir.isSelected()) {
            long porHoja = archivo.length() / hojasArchivo;
            if (porHoja < 60 * 1024) {
                avisar = true;
                avisoComprimir.setText("⚠ Este PDF ya es liviano: pesa unos " + Math.max(1, porHoja / 1024)
                        + " KB por hoja. Comprimir casi no le va a bajar el peso y" + (hojasArchivo > 2000 ?
                        " con " + Dividir.miles(hojasArchivo) + " hojas tarda bastante" : " tarda")
                        + ". Le conviene dejar esta casilla apagada.");
            }
        }
        avisoComprimir.setVisible(avisar);
        avisoComprimir.setManaged(avisar);
    }

    private static Tooltip ayuda(String texto) {
        Tooltip t = new Tooltip(texto);
        t.setWrapText(true);
        t.setMaxWidth(420);
        t.setShowDuration(Duration.seconds(60));
        t.setShowDelay(Duration.millis(350));
        return t;
    }

    private void mostrarCajaPartes(boolean si) {
        cajaPartes.setVisible(si);
        cajaPartes.setManaged(si);
    }

    private void alCambiarOpcion() {
        olvidarPlan();
        if (verPartes.isSelected()) {
            calcular();
        }
    }

    private void olvidarPlan() {
        plan = null;
        planArchivo = null;
    }

    private void mostrarEjemplo() {
        String base = Dividir.limpiarNombre(nombre.getText().isBlank() && archivo != null ?
                Motor.sinExtension(archivo.getName()) : nombre.getText().isBlank() ? "balanza" : nombre.getText());
        ejemplo.setText("Así salen: \"" + Dividir.nombreParte(base, 1) + ".pdf\", \"" + Dividir.nombreParte(base, 2)
                + ".pdf\"… todas dentro de \"" + Dividir.nombreZip(base) + "\".");
    }

    private static String textoHojas(List<Integer> hojas) {
        if (hojas.size() == 1) {
            return "hoja " + (hojas.get(0) + 1);
        }
        return "hojas " + (hojas.get(0) + 1) + " a " + (hojas.get(hojas.size() - 1) + 1);
    }

    private Dividir.Nivel nivelElegido() {
        if (!comprimir.isSelected()) {
            return null;
        }
        return nivel.getSelectedToggle() == null ? Dividir.Nivel.MEDIA :
                (Dividir.Nivel) nivel.getSelectedToggle().getUserData();
    }

    // ------------------------------------------------------------ archivo
    private void elegir() {
        List<File> f = Ui.elegirPdfs(this, false);
        if (f != null && !f.isEmpty()) {
            recibir(f);
        }
    }

    void recibir(List<File> rutas) {
        if (rutas == null || rutas.isEmpty()) {
            return;
        }
        File pdf = rutas.stream().filter(f -> f.isFile() && f.getName().toLowerCase().endsWith(".pdf")).findFirst()
                .orElse(null);
        if (pdf == null) {
            Ui.aviso(this, "Eso no es un PDF. Dividir por MB trabaja con un PDF a la vez: elija o arrastre un "
                    + "archivo .pdf.");
            return;
        }
        String c = null;
        if (Motor.pideClave(pdf)) {
            c = Ui.pedirClave(this, pdf.getName(),
                    "Las partes salen SIN contraseña (el PDF original no se toca).");
            if (c == null) {
                return;
            }
        }
        try {
            Motor.Previa p = Ui.abrirPrevia(this, pdf, c);
            turno.incrementAndGet(); // si estaba calculando las partes del PDF anterior, se deja
            borrarComprimidos();
            archivo = pdf;
            clave = c;
            olvidarPlan();
            vista.abrir(p);
            lblArchivo.setText(pdf.getName() + "  ·  " + p.hojas() + (p.hojas() == 1 ? " hoja" : " hojas") + "  ·  "
                    + Dividir.textoPeso(pdf.length()));
            nombre.setText(Motor.sinExtension(pdf.getName()));
            hojasArchivo = p.hojas();
            mostrarAvance(false);
            revisarComprimir();
            btnDividir.setDisable(false);
            if (verPartes.isSelected()) {
                calcular();
            } else {
                lblResumen.setText("Las partes se calculan al darle a \"Dividir y guardar\".");
            }
            if (rutas.size() > 1) {
                Platform.runLater(() -> Ui.aviso(this, "Dividir por MB trabaja un PDF a la vez: se abrió \""
                        + pdf.getName() + "\"."));
            }
        } catch (Exception e) {
            Ui.error(this, Ui.textoError(e));
        }
    }

    private void borrarComprimidos() {
        for (File f : comprimidos.values()) {
            if (archivo == null || !f.equals(archivo)) {
                try {
                    Files.deleteIfExists(f.toPath());
                } catch (IOException e) {
                    f.deleteOnExit();
                }
            }
        }
        comprimidos.clear();
    }

    private static String claveComprimido(File f, Dividir.Nivel n) {
        return f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length() + "|" + n.name();
    }

    // ------------------------------------------------------------ vista previa de las partes
    private void rotular() {
        if (!vista.hayPdf()) {
            return;
        }
        int i = vista.indice();
        String parte = "";
        if (plan != null && verPartes.isSelected()) {
            int k = plan.parteDe(i);
            if (k >= 0) {
                parte = "  ·  Parte " + (k + 1) + " de " + plan.cantidad();
                // como una etiqueta del color de la parte (se lee en tema claro y oscuro)
                vista.lblHoja.setStyle("-fx-font-weight: bold; -fx-text-fill: " + FUERTES[k % FUERTES.length]
                        + "; -fx-background-color: " + FONDOS[k % FONDOS.length]
                        + "; -fx-background-radius: 4; -fx-padding: 2 8 2 8;");
            }
        } else {
            vista.lblHoja.setStyle("-fx-font-weight: bold;");
        }
        vista.lblHoja.setText("Hoja " + (i + 1) + " de " + vista.total() + parte);
        for (int n = 0; n < cuadritos.size(); n++) {
            Label q = cuadritos.get(n);
            boolean actual = n == i;
            if (actual != q.getStyleClass().contains("dividir-actual")) {
                if (actual) {
                    q.getStyleClass().add("dividir-actual");
                } else {
                    q.getStyleClass().remove("dividir-actual");
                }
                q.setStyle(estiloCuadrito(n));
            }
        }
    }

    /** Calcula el plan en segundo plano (solo con "Ver las partes" encendido). */
    private void calcular() {
        espera.stop();
        if (archivo == null || !verPartes.isSelected()) {
            return;
        }
        Long limite = Dividir.limite(mb.getText());
        if (limite == null) {
            lblResumen.setText("Escriba cuántos MB puede pesar cada parte (por ejemplo 10).");
            mostrarAvance(false);
            mostrarPlan(null);
            return;
        }
        long t = turno.incrementAndGet();
        File entrada = archivo;
        String c = clave;
        Dividir.Nivel n = nivelElegido();
        lblResumen.setText("");
        ponerAvance(-1, n == null ? "Calculando las partes…" : "Comprimiendo y calculando las partes…");
        Ui.Progreso avance = new Ui.Progreso() {
            private long ultimo;

            @Override
            public void poner(double fraccion, String texto) {
                long ahora = System.currentTimeMillis();
                if (ahora - ultimo < 150) {
                    return;
                }
                ultimo = ahora;
                Platform.runLater(() -> {
                    if (turno.get() == t && texto != null) {
                        ponerAvance(fraccion, texto);
                    }
                });
            }

            @Override
            public boolean cancelado() {
                return turno.get() != t;
            }
        };
        HILO.submit(() -> {
            try {
                File fuente = entrada;
                String claveFuente = c;
                File comprimido = null;
                if (n != null) {
                    String k = claveComprimido(entrada, n);
                    File hecho = comprimidos.get(k);
                    if (hecho == null || !hecho.isFile()) {
                        File tmp = File.createTempFile("pdfsam_dividir_", ".pdf");
                        tmp.deleteOnExit();
                        if (Dividir.comprimir(entrada, c, n, tmp, avance, 0, 0.5)) {
                            hecho = tmp;
                        } else {
                            Files.deleteIfExists(tmp.toPath());
                            hecho = entrada; // comprimir no lo hace más liviano: se usa el original
                        }
                        comprimidos.put(k, hecho);
                    }
                    if (!hecho.equals(entrada)) {
                        fuente = hecho;
                        claveFuente = null;
                        comprimido = hecho;
                    }
                }
                if (turno.get() != t) {
                    return;
                }
                Dividir.Plan nuevo;
                try (PDDocument doc = Motor.abrir(fuente, claveFuente)) {
                    nuevo = Dividir.planear(doc, limite, avance, n == null ? 0 : 0.5, 1);
                }
                File usado = comprimido;
                Platform.runLater(() -> {
                    if (turno.get() != t) {
                        return;
                    }
                    plan = nuevo;
                    planArchivo = entrada;
                    planLimite = limite;
                    planNivel = n;
                    mostrarAvance(false);
                    mostrarPlan(nuevo);
                    resumen(nuevo, entrada, usado, n);
                });
            } catch (Dividir.Cancelado e) {
                // se cambió algo mientras calculaba: ya viene otro cálculo
            } catch (Exception e) {
                Platform.runLater(() -> {
                    if (turno.get() == t) {
                        mostrarAvance(false);
                        mostrarPlan(null);
                        lblResumen.setText("No se pudo calcular: " + Ui.textoError(e));
                    }
                });
            }
        });
    }

    private void resumen(Dividir.Plan p, File entrada, File comprimido, Dividir.Nivel n) {
        long total = p.pesos().stream().mapToLong(Long::longValue).sum();
        StringBuilder sb = new StringBuilder(p.cantidad() == 1 ? "Resultado: 1 parte" :
                "Resultado: " + p.cantidad() + " partes");
        sb.append("  ·  ≈ ").append(Dividir.textoPeso(total)).append(" en total");
        if (n != null) {
            sb.append(comprimido != null ? "\nComprimido (" + n.texto.toLowerCase() + "): "
                    + Dividir.textoPeso(entrada.length()) + " → " + Dividir.textoPeso(comprimido.length())
                    : "\nComprimir no lo hace más liviano: se divide el original.");
        }
        if (!p.pesadas().isEmpty()) {
            sb.append("\n⚠ ").append(p.pesadas().size() == 1 ? "1 hoja pesa" : p.pesadas().size() + " hojas pesan")
                    .append(" más que el límite (va sola en su parte): ").append(Motor.textoHojas(p.pesadas()));
        }
        if (p.cantidad() == 1) {
            sb.append("\nTodo el PDF cabe en una sola parte.");
        }
        lblResumen.setText(sb.toString());
    }

    private String estiloCuadrito(int hoja) {
        if (plan == null) {
            return "";
        }
        int k = plan.parteDe(hoja);
        String fondo = k < 0 ? "#eeeeee" : FONDOS[k % FONDOS.length];
        String letra = k < 0 ? "#555555" : FUERTES[k % FUERTES.length];
        boolean muyPesada = plan.pesadas().contains(hoja);
        boolean actual = vista.hayPdf() && vista.indice() == hoja;
        String borde = actual ? "#000000" : muyPesada ? "#e67e00" : letra;
        double ancho = actual || muyPesada ? 2.5 : 1;
        return "-fx-background-color: " + fondo + "; -fx-text-fill: " + letra + "; -fx-border-color: " + borde
                + "; -fx-border-width: " + ancho + "; -fx-font-size: 0.85em; -fx-font-weight: bold; "
                + "-fx-alignment: center; -fx-background-radius: 3; -fx-border-radius: 3;";
    }

    private void mostrarPlan(Dividir.Plan p) {
        mapa.getChildren().clear();
        cuadritos.clear();
        barraColores.getChildren().clear();
        listaPartes.getItems().clear();
        if (p == null) {
            rotular();
            return;
        }
        List<Integer> partes = new ArrayList<>();
        for (int k = 0; k < p.cantidad(); k++) {
            partes.add(k);
        }
        listaPartes.getItems().setAll(partes);
        boolean gigante = p.hojas() > HOJAS_CUADRITOS;
        scrollMapa.setVisible(!gigante);
        scrollMapa.setManaged(!gigante);
        cajaBarra.setVisible(gigante);
        cajaBarra.setManaged(gigante);
        listaPartes.setPrefWidth(gigante ? 440 : 330); // con barra hay espacio: que se lea el peso completo
        listaPartes.setMinWidth(gigante ? 380 : 250);
        notaPartes.setText(gigante ? "Este PDF tiene " + Dividir.miles(p.hojas()) + " hojas: en vez de un "
                + "cuadrito por hoja se muestra la lista de partes y una barra de colores (es más rápido y se ve "
                + "mejor). Dele clic a una parte para ver su primera hoja." : NOTA_CUADRITOS);
        if (gigante) {
            for (int k = 0; k < p.cantidad(); k++) {
                int parte = k;
                List<Integer> hojas = p.partes().get(k);
                Region r = new Region();
                boolean pesada = hojas.size() == 1 && p.pesadas().contains(hojas.get(0));
                r.setStyle("-fx-background-color: " + FUERTES[k % FUERTES.length] + "; -fx-border-color: "
                        + (pesada ? "#e67e00" : FONDOS[k % FONDOS.length]) + "; -fx-border-width: "
                        + (pesada ? "2" : "0 1 0 0") + ";");
                Tooltip.install(r, new Tooltip("Parte " + (k + 1) + " · " + textoHojas(hojas) + " ("
                        + Dividir.miles(hojas.size()) + (hojas.size() == 1 ? " hoja" : " hojas") + ") · ≈ "
                        + Dividir.textoPeso(p.pesos().get(k)) + (pesada ? "\n⚠ Esta hoja sola pesa más que el "
                        + "límite." : "")));
                r.setOnMouseClicked(e -> {
                    listaPartes.getSelectionModel().select(Integer.valueOf(parte));
                    listaPartes.scrollTo(parte);
                    vista.irA(hojas.get(0));
                });
                r.setCursor(javafx.scene.Cursor.HAND);
                barraColores.getChildren().add(r);
            }
            barraColores.requestLayout();
            rotular();
            return;
        }
        for (int i = 0; i < p.hojas(); i++) {
            int hoja = i;
            Label q = new Label(String.valueOf(i + 1) + (p.pesadas().contains(i) ? " ⚠" : ""));
            q.setMinSize(38, 26);
            q.setPrefSize(p.pesadas().contains(i) ? 52 : 38, 26);
            q.setStyle(estiloCuadrito(i));
            int k = p.parteDe(i);
            q.setTooltip(new Tooltip("Hoja " + (i + 1) + (k >= 0 ? " · va en la parte " + (k + 1) : "")
                    + (p.pesadas().contains(i) ? "\nEsta hoja sola pesa más que el límite: va sola en su parte." :
                    "")));
            q.setOnMouseClicked(e -> vista.irA(hoja));
            cuadritos.add(q);
        }
        mapa.getChildren().addAll(cuadritos);
        rotular();
    }

    /** ¿El plan que ya está sirve para guardar con estas opciones? */
    private boolean planSirve(long limite, Dividir.Nivel n) {
        return plan != null && archivo != null && archivo.equals(planArchivo) && planLimite == limite
                && planNivel == n;
    }

    // ------------------------------------------------------------ guardar
    private void dividir() {
        if (archivo == null) {
            return;
        }
        Long limite = Dividir.limite(mb.getText());
        if (limite == null) {
            Ui.aviso(this, "Escriba cuántos MB puede pesar cada parte, por ejemplo 10.");
            return;
        }
        if (limite < Dividir.MB / 10) {
            Ui.aviso(this, "El peso máximo es muy chico. Escriba al menos 0,1 MB.");
            return;
        }
        Dividir.Nivel n = nivelElegido();
        File entrada = archivo;
        String c = clave;
        String base = Dividir.limpiarNombre(nombre.getText().isBlank() ? Motor.sinExtension(entrada.getName()) :
                nombre.getText());
        Dividir.Plan hecho = planSirve(limite, n) ? plan : null;
        // ¿cabe todo en una sola parte? (se sabe seguro con el plan; sin plan, si el original ya pesa menos)
        boolean unaSola = hecho != null ? hecho.cantidad() == 1 : n == null && entrada.length() <= limite;
        if (unaSola && !Ui.pregunta(this, "\"" + entrada.getName() + "\" pesa " + Dividir.textoPeso(entrada.length())
                + ", menos que " + mb.getText().trim() + " MB: queda en UNA sola parte (no hace falta dividirlo).\n\n"
                + "¿Lo guardo igual dentro del ZIP como \"" + Dividir.nombreParte(base, 1) + ".pdf\"?",
                "Cabe en una sola parte")) {
            return;
        }
        boolean avisar = pesadaAvisar.isSelected();
        boolean preguntado = false;
        if (hecho != null && avisar && !hecho.pesadas().isEmpty()) {
            if (!Ui.pregunta(this, textoPesadas(hecho), "Hojas que pesan más que el límite")) {
                return;
            }
            preguntado = true;
        }
        File zip = Ui.guardarComo(this, new File(entrada.getParentFile(), Dividir.nombreZip(base)), "ZIP", ".zip",
                "¿Dónde guardo el ZIP con las partes?");
        if (zip == null) {
            return;
        }
        if (zip.getAbsoluteFile().equals(entrada.getAbsoluteFile())) {
            Ui.aviso(this, "Elija otro nombre: así el PDF original no se reemplaza.");
            return;
        }
        Config.poner("dividir.mb", mb.getText().trim());
        Config.poner("dividir.pesada", avisar ? "avisar" : "sola");
        if (nivel.getSelectedToggle() != null) {
            Config.poner("dividir.nivel", ((Dividir.Nivel) nivel.getSelectedToggle().getUserData()).name());
        }
        Config.guardar();

        // si para la vista previa ya se comprimió (o se vio que no conviene), se usa eso mismo
        File yaComprimido = null;
        Dividir.Nivel nivelTrabajo = n;
        if (n != null) {
            File f = comprimidos.get(claveComprimido(entrada, n));
            if (f != null && f.isFile()) {
                if (f.equals(entrada)) {
                    nivelTrabajo = null; // ya se sabe que comprimir no ayuda
                } else {
                    yaComprimido = f;
                }
            }
        }
        Dividir.Consulta consulta = avisar && !preguntado ?
                p -> Boolean.TRUE.equals(Ui.enFx(() -> Ui.pregunta(this, textoPesadas(p),
                        "Hojas que pesan más que el límite"))) : null;
        Dividir.Nivel nt = nivelTrabajo;
        File yc = yaComprimido;
        boolean pidioComprimir = n != null;
        Ui.enSegundoPlano(this, "Dividiendo el PDF", true,
                p -> Dividir.dividir(entrada, c, limite, nt, base, zip, hecho, yc, consulta, p),
                r -> terminado(r, limite, pidioComprimir), e -> {
                    if (e instanceof Dividir.Cancelado) {
                        Ui.aviso(this, "Se canceló. No se guardó nada (el PDF original sigue igual).");
                    } else {
                        Ui.error(this, Ui.textoError(e));
                    }
                });
    }

    private static String textoPesadas(Dividir.Plan p) {
        return (p.pesadas().size() == 1 ? "La hoja " : "Las hojas ") + Motor.textoHojas(p.pesadas())
                + (p.pesadas().size() == 1 ? " pesa" : " pesan") + " más que el límite de "
                + Dividir.textoPeso(p.limite()) + " por sí sola" + (p.pesadas().size() == 1 ? "" : "s")
                + ". Una hoja no se puede partir, así que va sola en su parte y esa parte pesará más que el "
                + "límite.\n\nSi quiere que pese menos: Cancele, marque \"Comprimir antes de dividir\" y pruebe "
                + "otra vez.\n\n¿Seguir así?";
    }

    private void terminado(Dividir.Resultado r, long limite, boolean pidioComprimir) {
        StringBuilder sb = new StringBuilder(r.partes().size() == 1 ? "1 parte dentro del ZIP:" :
                r.partes().size() + " partes dentro del ZIP:");
        int mostrar = Math.min(12, r.partes().size());
        for (int i = 0; i < mostrar; i++) {
            Dividir.Parte x = r.partes().get(i);
            sb.append("\n• ").append(x.archivo().getName()).append(" — ")
                    .append(x.hojas() == 1 ? "hoja " + (x.desde() + 1) : "hojas " + (x.desde() + 1) + " a " + (x.hasta() + 1))
                    .append(" — ").append(Dividir.textoPeso(x.peso())).append(x.peso() > limite ? "  ⚠" : "");
        }
        if (r.partes().size() > mostrar) {
            sb.append("\n… y ").append(r.partes().size() - mostrar).append(" más.");
        }
        if (r.comprimido()) {
            sb.append("\n\nAntes de dividir se comprimió: ").append(Dividir.textoPeso(r.pesoOriginal())).append(" → ")
                    .append(Dividir.textoPeso(r.pesoComprimido())).append(".");
        } else if (pidioComprimir) {
            sb.append("\n\nComprimir no lo hacía más liviano: se dividió el original (con su calidad).");
        }
        if (r.partes().stream().anyMatch(x -> x.peso() > limite)) {
            sb.append("\n\n⚠ = esa parte pesa más que el límite porque es una sola hoja que ya pesaba más.");
        }
        Ui.terminado(this, r.zip(), "PDF dividido", sb.toString());
    }

    // ------------------------------------------------------------ para las pruebas
    /** Solo para pruebas: escribe el peso y prende la vista previa de las partes. */
    void verPartesParaPrueba(String megas) {
        mb.setText(megas);
        verPartes.setSelected(true);
    }

    /** Solo para pruebas: el plan que se ve ahora (null si ninguno). */
    Dividir.Plan planParaPrueba() {
        return plan;
    }
}
