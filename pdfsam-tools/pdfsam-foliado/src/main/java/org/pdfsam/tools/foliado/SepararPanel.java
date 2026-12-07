/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import javafx.geometry.Insets;
import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Separar por texto: parte un PDF grande cada vez que aparece un RTN (o un texto que usted elija). Cada archivo nuevo
 * se llama con el texto encontrado (ej. 08011999123456.pdf). Antes de guardar se ve cómo quedan los grupos, con
 * colores; todos los archivos salen juntos en un ZIP.
 */
class SepararPanel extends BorderPane {
    private File archivo;
    private String clave;
    private List<Object> plan = new ArrayList<>();
    private final ToggleGroup modo = new ToggleGroup();
    private final RadioButton rtn = new RadioButton("RTN (14 dígitos, con o sin guiones)");
    private final RadioButton texto = new RadioButton("Un texto o palabra");
    private final TextField txt = Ui.campo("");
    private final CheckBox ocr = new CheckBox("Leer también hojas escaneadas (OCR, más lento)");
    private final ListView<String> lista = new ListView<>();
    private final Label lblArchivo = new Label("");
    private final Label estado = new Label("");
    private final Button btn;
    private final VistaPrevia vista;
    private final FlowPane mapa = new FlowPane(3, 3);

    SepararPanel() {
        Ui.estilo(this);
        Button elegir = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        elegir.setMaxWidth(Double.MAX_VALUE);
        Button lote = Ui.boton("Separar una carpeta o comprimido", UniconsLine.FOLDER, () -> {
        });
        lote.setMaxWidth(Double.MAX_VALUE);
        lote.setTooltip(HerramientaSimple.ayuda("Separa TODOS los PDF de una carpeta (con sus subcarpetas) o de un "
                + "comprimido. Cada PDF queda como un ZIP con sus partes, en su misma carpeta."));
        ContextMenu menu = new ContextMenu();
        MenuItem mc = new MenuItem("Elegir carpeta");
        mc.setOnAction(e -> {
            File f = Ui.elegirCarpeta(this, "Elegir la carpeta (se incluyen todas las subcarpetas)", null);
            if (f != null) {
                lote(f);
            }
        });
        MenuItem mz = new MenuItem("Elegir comprimido (ZIP, RAR, 7z...)");
        mz.setOnAction(e -> {
            File f = Ui.elegirComprimido(this);
            if (f != null) {
                lote(f);
            }
        });
        menu.getItems().addAll(mc, mz);
        lote.setOnAction(e -> menu.show(lote, Side.BOTTOM, 0, 0));
        lblArchivo.setWrapText(true);
        lblArchivo.setStyle("-fx-font-weight: bold;");
        rtn.setToggleGroup(modo);
        texto.setToggleGroup(modo);
        rtn.setSelected(true);
        rtn.setTooltip(HerramientaSimple.ayuda("Busca en cada hoja un RTN (14 dígitos, como 08011999123456 o "
                + "0801-1999-123456). Cada vez que aparece un RTN distinto empieza un archivo nuevo, que se llama con "
                + "ese RTN. Las hojas sin RTN se quedan con el archivo anterior."));
        texto.setTooltip(HerramientaSimple.ayuda("Busca la palabra o texto que escriba abajo. Cada hoja donde aparece "
                + "empieza un archivo nuevo, y se llama como la línea donde aparece."));
        txt.setTooltip(HerramientaSimple.ayuda("Lo que se busca (no importan mayúsculas o minúsculas)."));
        txt.textProperty().addListener((o, a, b) -> {
            if (!b.isEmpty()) {
                texto.setSelected(true);
            }
        });
        Label nota = Controles.nota("Con texto: cada hoja donde aparece empieza un archivo nuevo, y se llama como la "
                + "línea donde aparece.");
        nota.setMinHeight(Region.USE_PREF_SIZE);
        ocr.setTooltip(HerramientaSimple.ayuda("Si el PDF es escaneado (fotos de hojas), la computadora no puede leer "
                + "el texto. Con esta casilla el programa reconoce las letras (OCR) en las hojas que no tienen texto. "
                + "Es más lento."));
        Button buscar = Ui.boton("Buscar", UniconsLine.SEARCH_ALT, this::calcular);
        buscar.setMaxWidth(Double.MAX_VALUE);
        buscar.setTooltip(HerramientaSimple.ayuda("Busca en todas las hojas y le muestra qué archivos se van a crear, "
                + "antes de guardar nada."));
        lista.setPrefHeight(220);
        estado.setWrapText(true);
        estado.setMinHeight(Region.USE_PREF_SIZE);
        estado.getStyleClass().add("foliado-acento");
        VBox izqC = new VBox(8, elegir, lote, lblArchivo, Controles.titulo("¿Qué busco?"), rtn, texto, txt, nota, ocr,
                buscar, Controles.titulo("Archivos que se van a crear"), lista, estado);
        izqC.setPadding(new Insets(10));
        ScrollPane s = new ScrollPane(izqC);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(s, Priority.ALWAYS);
        btn = Ui.boton("Separar y guardar…", UniconsLine.FILE_EXPORT, this::separar);
        btn.getStyleClass().addAll("footer-button", "run-button");
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.setDisable(true);
        btn.setTooltip(HerramientaSimple.ayuda("Guarda cada archivo de la lista, todos juntos en un ZIP. El PDF "
                + "original no se toca."));
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-separar"));
        manual.setMaxWidth(Double.MAX_VALUE);
        VBox abajo = new VBox(6, btn, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(s, abajo);
        izq.setPrefWidth(380);
        izq.setMinWidth(300);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        vista = new VistaPrevia("Arrastre aquí el PDF a separar", "Busca cada RTN y arma un archivo por cada uno.",
                List.of(Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir)), this::recibir);
        vista.lblAyuda.setText("Vista previa (todavía no se guarda nada). Abajo: cada color es un archivo.");
        vista.alCambiarHoja(() -> {
            if (vista.hayPdf()) {
                vista.lblHoja.setText("Hoja " + (vista.indice() + 1) + " de " + vista.total());
            }
        });
        mapa.setPadding(new Insets(6));
        ScrollPane sm = new ScrollPane(mapa);
        sm.setFitToWidth(true);
        sm.setPrefHeight(130);
        sm.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        BorderPane der = new BorderPane(vista);
        der.setBottom(sm);
        setCenter(der);
        BorderPane.setMargin(der, new Insets(0, 0, 0, 4));
        lista.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> {
            int k = b.intValue();
            if (k >= 0 && k < plan.size()) {
                List<Object> hojas = Json.comoLista(Json.comoLista(plan.get(k)).get(1));
                if (!hojas.isEmpty()) {
                    vista.irA((int) Json.entero(hojas.get(0), 0));
                }
            }
        });
    }

    private void elegir() {
        List<File> f = Ui.elegirPdfs(this, false);
        if (f != null && !f.isEmpty()) {
            recibir(f);
        }
    }

    void recibir(List<File> rutas) {
        if (rutas.size() == 1 && (rutas.get(0).isDirectory() || Comprimidos.es(rutas.get(0).getName()))) {
            if (Ui.pregunta(this, "¿Separar todos los PDF de \"" + rutas.get(0).getName() + "\"?",
                    "Separar por texto")) {
                lote(rutas.get(0));
            }
            return;
        }
        File pdf = rutas.stream().filter(f -> f.isFile() && f.getName().toLowerCase().endsWith(".pdf")).findFirst()
                .orElse(null);
        if (pdf == null) {
            Ui.aviso(this, "Eso no es un PDF. Elija un archivo .pdf, una carpeta o un comprimido.");
            return;
        }
        String c = null;
        if (Motor.pideClave(pdf)) {
            c = Ui.pedirClave(this, pdf.getName(), null);
            if (c == null) {
                return;
            }
        }
        try {
            Motor.Previa p = Ui.abrirPrevia(this, pdf, c);
            vista.abrir(p);
            archivo = pdf;
            clave = c;
            lblArchivo.setText(pdf.getName() + "  ·  " + p.hojas() + (p.hojas() == 1 ? " hoja" : " hojas"));
            calcular();
        } catch (Exception e) {
            Ui.error(this, Ui.textoError(e));
        }
    }

    private Object[] buscar() {
        if (rtn.isSelected()) {
            return new Object[] { "rtn", true };
        }
        return new Object[] { txt.getText().trim(), false };
    }

    private void calcular() {
        if (archivo == null) {
            return;
        }
        Object[] b = buscar();
        if (String.valueOf(b[0]).isEmpty()) {
            Ui.aviso(this, "Escriba el texto a buscar.");
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        File entrada = archivo;
        String c = clave;
        boolean conOcr = ocr.isSelected();
        Ui.enSegundoPlano(this, "Buscando", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                Object r = m.llamar("motor_pdf.planificar_separacion", Json.mapa("ruta", entrada.getAbsolutePath(),
                        "buscar", b[0], "es_patron", b[1], "clave", c, "usar_ocr", conOcr), p);
                m.terminar();
                return r;
            }
        }, r -> mostrar(Json.comoLista(r)), e -> {
            if (!(e instanceof Dividir.Cancelado)) {
                Ui.error(this, Ui.textoError(e));
            }
        });
    }

    private static String rango(List<Object> hojas) {
        long a = Json.entero(hojas.get(0), 0) + 1, b = Json.entero(hojas.get(hojas.size() - 1), 0) + 1;
        return a == b ? "hoja " + a : "hojas " + a + "–" + b;
    }

    private void mostrar(List<Object> nuevo) {
        plan = nuevo;
        lista.getItems().clear();
        mapa.getChildren().clear();
        int[] parteDe = new int[Math.max(0, vista.total())];
        java.util.Arrays.fill(parteDe, -1);
        int encontrados = 0;
        for (int k = 0; k < plan.size(); k++) {
            List<Object> g = Json.comoLista(plan.get(k));
            String nombre = Dividir.limpiarNombre(Json.texto(g.get(0)));
            List<Object> hojas = Json.comoLista(g.get(1));
            lista.getItems().add(nombre + ".pdf   (" + rango(hojas) + ")");
            if (!"Sin_texto_inicial".equals(Json.texto(g.get(0)))) {
                encontrados++;
            }
            for (Object h : hojas) {
                int i = (int) Json.entero(h, -1);
                if (i >= 0 && i < parteDe.length) {
                    parteDe[i] = k;
                }
            }
        }
        for (int i = 0; i < parteDe.length; i++) {
            int k = parteDe[i];
            Label q = new Label(String.valueOf(i + 1));
            q.setMinSize(38, 26);
            q.setStyle("-fx-background-color: " + (k < 0 ? "#eeeeee" : DividirPanel.FONDOS[k % DividirPanel.FONDOS.length])
                    + "; -fx-text-fill: " + (k < 0 ? "#555" : DividirPanel.FUERTES[k % DividirPanel.FUERTES.length])
                    + "; -fx-border-color: " + (k < 0 ? "#999" : DividirPanel.FUERTES[k % DividirPanel.FUERTES.length])
                    + "; -fx-font-weight: bold; -fx-alignment: center; -fx-font-size: 0.85em;");
            int hoja = i;
            q.setOnMouseClicked(e -> vista.irA(hoja));
            if (k >= 0) {
                q.setTooltip(new Tooltip("Hoja " + (i + 1) + " · va en " + lista.getItems().get(k)));
            }
            mapa.getChildren().add(q);
        }
        btn.setDisable(encontrados == 0);
        estado.setText(encontrados == 0 ? "No se encontró el texto en ninguna hoja. Si es escaneado, marque \"Leer "
                + "también hojas escaneadas\"." : "Se van a crear " + plan.size() + " archivos.");
    }

    private void separar() {
        String base = Dividir.limpiarNombre(Motor.sinExtension(archivo.getName()));
        File zip = Ui.guardarComo(this, new File(archivo.getAbsoluteFile().getParentFile(),
                base + " " + Dividir.palabraComo(base, "separado") + ".zip"), "ZIP", ".zip", "¿Dónde guardo el ZIP?");
        if (zip == null) {
            return;
        }
        List<Object> p2 = new ArrayList<>(plan);
        File entrada = archivo;
        String c = clave;
        Ui.enSegundoPlano(this, "Separando", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                Object r = m.llamar("ayudas.separar_zip", Json.mapa("ruta", entrada.getAbsolutePath(), "salida_zip",
                        zip.getAbsolutePath(), "plan", p2, "clave", c), p);
                m.terminar();
                return r;
            }
        }, r -> Ui.terminado(this, zip, "PDF separado", Json.entero(Json.comoLista(r).get(1), 0)
                + " archivos dentro del ZIP"), e -> Ui.error(this, Ui.textoError(e)));
    }

    private void lote(File origen) {
        Object[] b = buscar();
        if (String.valueOf(b[0]).isEmpty()) {
            Ui.aviso(this, "Escriba el texto a buscar.");
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        boolean conOcr = ocr.isSelected();
        Lote.Operacion op = (entrada, salida, c) -> {
            File zip = new File(salida.getParentFile(), Motor.sinExtension(salida.getName()) + ".zip");
            MotorExtra.compartido("lote").llamar("ayudas.separar_lote", Json.mapa("ruta", entrada.getAbsolutePath(),
                    "salida_zip", zip.getAbsolutePath(), "buscar", b[0], "es_patron", b[1], "usar_ocr", conOcr,
                    "clave", c), null);
        };
        LoteUi.procesar(this, origen, op, "separado", "Separar por texto", null);
    }

    // ------------------------------------------------------------ para las pruebas
    int archivosParaPrueba() {
        return plan.size();
    }

    void calcularParaPrueba() {
        calcular();
    }
}
