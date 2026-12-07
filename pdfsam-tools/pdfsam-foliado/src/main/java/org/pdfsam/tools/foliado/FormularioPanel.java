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
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Llenar formularios PDF: cada campo del PDF sale como una casilla para escribir o marcar, con la hoja al lado.
 * Opción de "aplanar" para que ya no se pueda cambiar.
 */
class FormularioPanel extends BorderPane {
    private File archivo;
    private String clave;
    private Motor.Previa previa;
    /** xref del campo -> el control donde se escribe */
    private final Map<Long, Node> controles = new LinkedHashMap<>();
    private final Map<Long, String> tipos = new LinkedHashMap<>();
    private final VBox campos = new VBox(4);
    private final Label lbl = new Label("");
    private final CheckBox aplanar = new CheckBox("Aplanar (que ya no se pueda cambiar)");
    private final VisorHoja visor = new VisorHoja();
    private final Button btnGuardar;
    private final VBox zona;

    FormularioPanel() {
        Ui.estilo(this);
        Button elegir = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        elegir.setMaxWidth(Double.MAX_VALUE);
        lbl.setWrapText(true);
        lbl.setMinHeight(Region.USE_PREF_SIZE);
        aplanar.setTooltip(HerramientaSimple.ayuda("Si la marca, lo que escribió queda \"pegado\" en la hoja: ya no "
                + "son casillas y nadie lo puede cambiar. Si no la marca, el PDF sigue siendo un formulario que se "
                + "puede volver a llenar."));
        VBox arriba = new VBox(8, elegir, lbl);
        arriba.setPadding(new Insets(10));
        campos.setPadding(new Insets(4, 10, 10, 10));
        ScrollPane s = new ScrollPane(campos);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(s, Priority.ALWAYS);
        btnGuardar = Ui.boton("Guardar PDF", UniconsLine.SAVE, this::guardar);
        btnGuardar.getStyleClass().addAll("footer-button", "run-button");
        btnGuardar.setMaxWidth(Double.MAX_VALUE);
        btnGuardar.setDisable(true);
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-formulario"));
        manual.setMaxWidth(Double.MAX_VALUE);
        VBox abajo = new VBox(6, aplanar, btnGuardar, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(arriba, s, abajo);
        izq.setPrefWidth(440);
        izq.setMinWidth(320);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);
        visor.modo = "libre";
        visor.alSoltarArchivos(this::recibir);
        Label z1 = new Label("Arrastre aquí el formulario PDF");
        z1.setStyle("-fx-font-size: 1.25em; -fx-font-weight: bold;");
        zona = new VBox(10, z1, new Label("Verá cada campo para llenarlo."),
                Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir));
        zona.setAlignment(Pos.CENTER);
        zona.setPadding(new Insets(30));
        zona.setMaxSize(520, 200);
        zona.getStyleClass().add("foliado-zona");
        StackPane centro = new StackPane(visor, zona);
        setCenter(centro);
        BorderPane.setMargin(centro, new Insets(0, 0, 0, 4));
    }

    private void elegir() {
        List<File> f = Ui.elegirPdfs(this, false);
        if (f != null && !f.isEmpty()) {
            recibir(f);
        }
    }

    void recibir(List<File> rutas) {
        File pdf = rutas.stream().filter(f -> f.isFile() && f.getName().toLowerCase().endsWith(".pdf")).findFirst()
                .orElse(null);
        if (pdf == null) {
            Ui.aviso(this, "Eso no es un PDF. Elija o arrastre un archivo .pdf.");
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        String c = null;
        if (Motor.pideClave(pdf)) {
            c = Ui.pedirClave(this, pdf.getName(), null);
            if (c == null) {
                return;
            }
        }
        String k = c;
        Ui.enSegundoPlano(this, "Leyendo el formulario", false, p -> {
            Object r = MotorExtra.consultar("motor_pdf.listar_campos", Json.mapa("ruta", pdf.getAbsolutePath(),
                    "clave", k));
            return new Object[] { r, new Motor.Previa(pdf, k) };
        }, r -> mostrar(pdf, k, Json.comoLista(r[0]), (Motor.Previa) r[1]), e -> Ui.error(this, Ui.textoError(e)));
    }

    private void mostrar(File pdf, String c, List<Object> lista, Motor.Previa p) {
        archivo = pdf;
        clave = c;
        previa = p;
        zona.setVisible(false);
        controles.clear();
        tipos.clear();
        campos.getChildren().clear();
        if (lista.isEmpty()) {
            lbl.setText("Este PDF no tiene campos para llenar. Para escribir encima use \"Editar y anotar\".");
            lbl.setStyle("-fx-text-fill: #d32f2f; -fx-font-weight: bold;");
            btnGuardar.setDisable(true);
        } else {
            lbl.setText(pdf.getName() + "  ·  " + lista.size() + " campos encontrados");
            lbl.setStyle("-fx-font-weight: bold;");
            btnGuardar.setDisable(false);
        }
        long pagActual = -1;
        for (Object o : lista) {
            Map<String, Object> cmp = Json.comoMapa(o);
            long pag = Json.entero(cmp.get("pag"), 0);
            if (pag != pagActual) {
                pagActual = pag;
                Label h = Controles.titulo("Hoja " + (pag + 1));
                h.getStyleClass().add("foliado-acento");
                h.setPadding(new Insets(10, 0, 2, 0));
                campos.getChildren().add(h);
            }
            long xref = Json.entero(cmp.get("xref"), -1);
            String tipo = Json.texto(cmp.get("tipo"));
            String etiqueta = Json.texto(cmp.get("etiqueta")).isBlank() ? Json.texto(cmp.get("nombre")) :
                    Json.texto(cmp.get("etiqueta"));
            Object valor = cmp.get("valor");
            String v = valor == null || "Off".equals(String.valueOf(valor)) ? "" : String.valueOf(valor);
            Node control;
            if ("casilla".equals(tipo) || "opcion".equals(tipo)) {
                CheckBox cb = new CheckBox(etiqueta);
                cb.setWrapText(true);
                cb.setSelected(!List.of("Off", "", "None", "False", "false").contains(String.valueOf(valor)));
                control = cb;
                campos.getChildren().add(cb);
            } else {
                Label l = new Label(etiqueta);
                l.setWrapText(true);
                l.setStyle("-fx-font-size: 0.92em;");
                List<Object> opciones = Json.comoLista(cmp.get("opciones"));
                if ("lista".equals(tipo) && !opciones.isEmpty()) {
                    ComboBox<String> cb = new ComboBox<>();
                    cb.setEditable(true);
                    opciones.forEach(x -> cb.getItems().add(String.valueOf(x)));
                    cb.setValue(v);
                    cb.setMaxWidth(Double.MAX_VALUE);
                    control = cb;
                } else {
                    TextField t = Ui.campo(v);
                    control = t;
                }
                int hoja = (int) pag;
                control.focusedProperty().addListener((ob, a, b) -> {
                    if (b) {
                        ver(hoja);
                    }
                });
                campos.getChildren().addAll(l, control);
            }
            controles.put(xref, control);
            tipos.put(xref, tipo);
        }
        ver(lista.isEmpty() ? 0 : (int) Json.entero(Json.comoMapa(lista.get(0)).get("pag"), 0));
    }

    private void ver(int pag) {
        if (previa != null) {
            visor.poner(previa, Math.max(0, Math.min(previa.hojas() - 1, pag)));
        }
    }

    private void guardar() {
        File salida = Ui.guardarComo(this, Ui.sugerir(archivo, "lleno"), "PDF", ".pdf", "Guardar el formulario");
        if (salida == null) {
            return;
        }
        if (salida.getAbsoluteFile().equals(archivo.getAbsoluteFile())) {
            Ui.aviso(this, "Elija otro nombre: así el PDF original no se reemplaza.");
            return;
        }
        List<Object> valores = new ArrayList<>();
        controles.forEach((xref, n) -> {
            Object v;
            if (n instanceof CheckBox cb) {
                v = cb.isSelected();
            } else if (n instanceof ComboBox<?> cb) {
                v = cb.getEditor() != null ? cb.getEditor().getText() : String.valueOf(cb.getValue());
            } else {
                v = ((TextField) n).getText();
            }
            valores.add(List.of(xref, v));
        });
        File entrada = archivo;
        String c = clave;
        boolean ap = aplanar.isSelected();
        Ui.enSegundoPlano(this, "Guardando", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar("ayudas.llenar_lista", Json.mapa("ruta", entrada.getAbsolutePath(), "salida",
                        salida.getAbsolutePath(), "valores", valores, "aplanar", ap, "clave", c), p);
                m.terminar();
            }
            return salida;
        }, r -> Ui.terminado(this, r, "Formulario guardado", ap ? "Quedó aplanado: ya no se puede cambiar." : null),
                e -> Ui.error(this, Ui.textoError(e)));
    }

    // ------------------------------------------------------------ para las pruebas
    int camposParaPrueba() {
        return controles.size();
    }

    void escribirParaPrueba(String texto) {
        controles.values().stream().filter(n -> n instanceof TextField).findFirst()
                .ifPresent(n -> ((TextField) n).setText(texto));
    }
}
