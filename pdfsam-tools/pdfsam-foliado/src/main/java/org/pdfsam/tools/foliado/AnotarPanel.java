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
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Editar y anotar: resaltar, subrayar, tachar, notas, cuadros de texto, rectángulos y corregir texto (buscar y
 * reemplazar). Todo se ve sobre la hoja antes de guardar.
 */
class AnotarPanel extends BorderPane {
    private static final String[][] HERRAMIENTAS = { { "resaltar", "Resaltar" }, { "subrayar", "Subrayar" },
            { "tachar", "Tachar" }, { "nota", "Nota" }, { "texto", "Cuadro de texto" }, { "rectangulo", "Rectángulo" } };
    /** nombre -> {r, g, b} (0..1) y color de pantalla */
    private static final Map<String, double[]> COLORES = new LinkedHashMap<>();
    private static final Map<String, String> PANTALLA = new LinkedHashMap<>();

    static {
        COLORES.put("Amarillo", new double[] { 1, 0.92, 0.2 });
        PANTALLA.put("Amarillo", "#ffe933");
        COLORES.put("Verde", new double[] { 0.45, 0.9, 0.45 });
        PANTALLA.put("Verde", "#73e673");
        COLORES.put("Rosa", new double[] { 1, 0.6, 0.8 });
        PANTALLA.put("Rosa", "#ff99cc");
        COLORES.put("Rojo", new double[] { 0.85, 0.1, 0.1 });
        PANTALLA.put("Rojo", "#d91a1a");
        COLORES.put("Azul", new double[] { 0.15, 0.4, 0.95 });
        PANTALLA.put("Azul", "#2666f2");
    }

    /** Un cambio: tipo, hoja (null = todas, solo en "reemplazar") y sus datos. */
    private static final class Anot {
        String tipo;
        Integer pag;
        double[] rect, punto;
        String texto, buscar, nuevo, color;

        Anot copia() {
            Anot a = new Anot();
            a.tipo = tipo;
            a.pag = pag;
            a.rect = rect == null ? null : rect.clone();
            a.punto = punto == null ? null : punto.clone();
            a.texto = texto;
            a.buscar = buscar;
            a.nuevo = nuevo;
            a.color = color;
            return a;
        }

        String visible() {
            return switch (tipo) {
                case "reemplazar" -> "✎ '" + buscar + "' → '" + nuevo + "' (" + (pag == null ? "todas las hojas" :
                        "hoja " + (pag + 1)) + ")";
                case "resaltar" -> "Resaltar";
                case "subrayar" -> "Subrayar";
                case "tachar" -> "Tachar";
                case "nota" -> "Nota: " + corto(texto);
                case "texto" -> "Cuadro de texto: " + corto(texto);
                default -> "Rectángulo";
            };
        }

        private static String corto(String s) {
            return s == null ? "" : s.length() > 20 ? s.substring(0, 20) + "…" : s;
        }
    }

    private File archivo;
    private String clave;
    private Motor.Previa previa;
    private final List<Anot> anot = new ArrayList<>();
    private final Deque<List<Anot>> deshacer = new ArrayDeque<>();
    private final ToggleGroup herr = new ToggleGroup();
    private final ComboBox<String> color = new ComboBox<>();
    private final VisorHoja visor = new VisorHoja();
    private final VisorHoja.ListaHojas hojas;
    private final ListView<String> lista = new ListView<>();
    private final List<Anot> enLista = new ArrayList<>();
    private final Label estado = new Label("");
    private final Label lblArchivo = new Label("");
    private final Button btnGuardar;
    private final VBox zona;

    AnotarPanel() {
        Ui.estilo(this);
        // barra de herramientas
        Button elegir = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        FlowPane barra = new FlowPane(6, 6);
        barra.getChildren().add(elegir);
        String[] ayudas = { "Dibuje un rectángulo sobre el texto a resaltar: se pintan las palabras que quedan adentro.",
                "Dibuje un rectángulo sobre el texto a subrayar.", "Dibuje un rectángulo sobre el texto a tachar.",
                "Haga clic donde va la nota: sale un globito que al abrir el PDF se lee al pasar el ratón.",
                "Dibuje el cuadro donde va el texto y escríbalo.", "Dibuje el rectángulo (un recuadro de color)." };
        for (int i = 0; i < HERRAMIENTAS.length; i++) {
            ToggleButton b = new ToggleButton(HERRAMIENTAS[i][1]);
            b.setUserData(HERRAMIENTAS[i][0]);
            b.setToggleGroup(herr);
            b.setTooltip(HerramientaSimple.ayuda(ayudas[i]));
            Ui.interruptor(b);
            barra.getChildren().add(b);
        }
        Button corregir = Ui.boton("Corregir texto", UniconsLine.EDIT_ALT, this::reemplazar);
        corregir.setTooltip(HerramientaSimple.ayuda("Busca un texto y lo cambia por otro: tapa el texto encontrado "
                + "con blanco y escribe el nuevo en el mismo lugar. Sirve para corregir un dato (un número, una "
                + "fecha)."));
        color.getItems().addAll(COLORES.keySet());
        color.setValue("Amarillo");
        color.setTooltip(HerramientaSimple.ayuda("El color de lo que va a marcar."));
        barra.getChildren().addAll(corregir, new Label("Color"), color);
        barra.setPadding(new Insets(8));
        barra.setAlignment(Pos.CENTER_LEFT);
        barra.getStyleClass().addAll(Style.CONTAINER.css());
        herr.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) {
                a.setSelected(true);
                return;
            }
            String h = String.valueOf(b.getUserData());
            visor.modo = "nota".equals(h) ? "punto" : "rect";
            estado.setText(switch (h) {
                case "resaltar" -> "Dibuje un rectángulo sobre el texto a resaltar.";
                case "subrayar" -> "Dibuje un rectángulo sobre el texto a subrayar.";
                case "tachar" -> "Dibuje un rectángulo sobre el texto a tachar.";
                case "nota" -> "Haga clic donde va la nota.";
                case "texto" -> "Dibuje el cuadro donde va el texto.";
                default -> "Dibuje el rectángulo.";
            });
            if ("resaltar".equals(h) && List.of("Rojo", "Azul").contains(color.getValue())) {
                color.setValue("Amarillo");
            }
            if (List.of("rectangulo", "texto", "tachar").contains(h)
                    && List.of("Amarillo", "Verde", "Rosa").contains(color.getValue())) {
                color.setValue("Rojo");
            }
        });
        setTop(barra);

        // izquierda
        lblArchivo.setWrapText(true);
        lblArchivo.setStyle("-fx-font-weight: bold;");
        estado.setWrapText(true);
        estado.setMinHeight(Region.USE_PREF_SIZE);
        estado.getStyleClass().add("foliado-acento");
        lista.setPrefHeight(200);
        Button quitar = Ui.boton("Quitar el elegido", UniconsLine.TRASH_ALT, this::quitar);
        quitar.setMaxWidth(Double.MAX_VALUE);
        quitar.setTooltip(HerramientaSimple.ayuda("Quita de la lista el cambio que marcó."));
        VBox izqC = new VBox(8, lblArchivo, estado, Controles.titulo("Cambios en esta hoja"), lista, quitar);
        izqC.setPadding(new Insets(10));
        ScrollPane s = new ScrollPane(izqC);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(s, Priority.ALWAYS);
        btnGuardar = Ui.boton("Guardar PDF", UniconsLine.SAVE, this::guardar);
        btnGuardar.getStyleClass().addAll("footer-button", "run-button");
        btnGuardar.setMaxWidth(Double.MAX_VALUE);
        btnGuardar.setDisable(true);
        Button des = Ui.boton("Deshacer", UniconsLine.REDO, this::deshacer);
        des.getGraphic().setScaleX(-1);
        des.setMaxWidth(Double.MAX_VALUE);
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-anotar"));
        manual.setMaxWidth(Double.MAX_VALUE);
        VBox abajo = new VBox(6, des, btnGuardar, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(s, abajo);
        izq.setPrefWidth(270);
        izq.setMinWidth(240);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        hojas = new VisorHoja.ListaHojas(this::irA);
        hojas.marca = i -> {
            long n = anot.stream().filter(a -> a.pag != null && a.pag == i).count();
            return n > 0 ? "✎ " + n : "";
        };
        hojas.getStyleClass().addAll(Style.CONTAINER.css());
        setRight(hojas);

        visor.alRect = this::alRect;
        visor.alPunto = this::alPunto;
        visor.alRedibujar = this::dibujarCapa;
        visor.alSoltarArchivos(this::recibir);
        Label z1 = new Label("Arrastre aquí el PDF");
        z1.setStyle("-fx-font-size: 1.25em; -fx-font-weight: bold;");
        zona = new VBox(10, z1, new Label("Luego elija una herramienta y márquelo sobre la hoja."),
                Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir));
        zona.setAlignment(Pos.CENTER);
        zona.setPadding(new Insets(30));
        zona.setMaxSize(520, 200);
        zona.getStyleClass().add("foliado-zona");
        StackPane centro = new StackPane(visor, zona);
        setCenter(centro);
        BorderPane.setMargin(centro, new Insets(0, 4, 0, 4));
        herr.getToggles().get(0).setSelected(true);
    }

    private String herramienta() {
        return herr.getSelectedToggle() == null ? "resaltar" : String.valueOf(herr.getSelectedToggle().getUserData());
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
        String c = null;
        if (Motor.pideClave(pdf)) {
            c = Ui.pedirClave(this, pdf.getName(), null);
            if (c == null) {
                return;
            }
        }
        try {
            Motor.Previa p = Ui.abrirPrevia(this, pdf, c);
            previa = p;
            archivo = pdf;
            clave = c;
            anot.clear();
            deshacer.clear();
            zona.setVisible(false);
            lblArchivo.setText(pdf.getName() + "  ·  " + p.hojas() + (p.hojas() == 1 ? " hoja" : " hojas"));
            hojas.poner(p);
            visor.poner(p, 0);
            hojas.elegir(0);
            btnGuardar.setDisable(false);
            actualizarLista();
        } catch (Exception e) {
            Ui.error(this, Ui.textoError(e));
        }
    }

    private void irA(int i) {
        if (previa != null) {
            visor.poner(previa, i);
            actualizarLista();
        }
    }

    private void antes() {
        List<Anot> copia = new ArrayList<>();
        anot.forEach(a -> copia.add(a.copia()));
        deshacer.push(copia);
    }

    private void alRect(double[] r) {
        String h = herramienta();
        if ("nota".equals(h)) {
            return;
        }
        Anot a = new Anot();
        a.tipo = h;
        a.pag = visor.indice();
        a.rect = r;
        a.color = color.getValue();
        if ("texto".equals(h)) {
            String t = Ui.pedirTexto(this, "Escriba el texto:", "Cuadro de texto", "");
            if (t == null) {
                return;
            }
            a.texto = t;
        }
        antes();
        anot.add(a);
        dibujarCapa();
        actualizarLista();
    }

    private void alPunto(double[] p) {
        String t = Ui.pedirTexto(this, "Escriba la nota:", "Nota", "");
        if (t == null) {
            return;
        }
        Anot a = new Anot();
        a.tipo = "nota";
        a.pag = visor.indice();
        a.punto = p;
        a.texto = t;
        antes();
        anot.add(a);
        dibujarCapa();
        actualizarLista();
    }

    private void reemplazar() {
        if (archivo == null) {
            Ui.aviso(this, "Primero elija el PDF.");
            return;
        }
        Dialog<ButtonType> d = new Dialog<>();
        d.initOwner(Ui.ventana(this));
        d.setTitle("Corregir texto");
        d.setHeaderText("Tapa el texto encontrado y escribe el nuevo en el mismo lugar.");
        TextField buscar = Ui.campo("");
        TextField nuevo = Ui.campo("");
        ToggleGroup donde = new ToggleGroup();
        RadioButton hoja = new RadioButton("Solo en esta hoja");
        hoja.setToggleGroup(donde);
        hoja.setSelected(true);
        RadioButton todas = new RadioButton("En todas las hojas");
        todas.setToggleGroup(donde);
        VBox v = new VBox(6, Controles.titulo("Buscar"), buscar, Controles.titulo("Cambiar por"), nuevo, hoja, todas);
        v.setPadding(new Insets(10));
        v.setPrefWidth(420);
        d.getDialogPane().setContent(v);
        ButtonType ok = new ButtonType("Aceptar", ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        Ui.estiloDialogo(d.getDialogPane());
        javafx.application.Platform.runLater(buscar::requestFocus);
        if (d.showAndWait().filter(b -> b == ok).isEmpty() || buscar.getText().isEmpty()) {
            return;
        }
        Integer pag = hoja.isSelected() ? visor.indice() : null;
        try {
            long veces = Json.entero(MotorExtra.consultar("ayudas.contar_texto", Json.mapa("ruta",
                    archivo.getAbsolutePath(), "buscar", buscar.getText(), "pag", pag, "clave", clave)), 0);
            if (veces == 0) {
                Ui.aviso(this, "No se encontró ese texto.");
                return;
            }
            Anot a = new Anot();
            a.tipo = "reemplazar";
            a.pag = pag;
            a.buscar = buscar.getText();
            a.nuevo = nuevo.getText();
            antes();
            anot.add(a);
            actualizarLista();
            estado.setText("Se cambiará " + veces + (veces == 1 ? " vez" : " veces") + " al guardar.");
        } catch (Exception e) {
            Ui.error(this, Ui.textoError(e));
        }
    }

    private void dibujarCapa() {
        visor.capa.getChildren().clear();
        for (Anot a : anot) {
            if (a.pag == null || a.pag != visor.indice() || "reemplazar".equals(a.tipo)) {
                continue;
            }
            Color c = Color.web(PANTALLA.getOrDefault(a.color, "#ffe933"));
            if ("nota".equals(a.tipo)) {
                double[] p = visor.aPantalla(a.punto[0], a.punto[1]);
                Rectangle n = new Rectangle(p[0] - 9, p[1] - 9, 18, 18);
                n.setFill(Color.web("#f5b301"));
                n.setStroke(Color.web("#b07d00"));
                Text t = new Text(p[0] - 5, p[1] + 5, "✎");
                n.setMouseTransparent(true);
                t.setMouseTransparent(true);
                visor.capa.getChildren().addAll(n, t);
                continue;
            }
            double[] r = visor.rectPantalla(a.rect);
            switch (a.tipo) {
                case "resaltar" -> {
                    Rectangle q = new Rectangle(r[0], r[1], r[2], r[3]);
                    q.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.45));
                    q.setMouseTransparent(true);
                    visor.capa.getChildren().add(q);
                }
                case "subrayar" -> {
                    Line l = new Line(r[0], r[1] + r[3], r[0] + r[2], r[1] + r[3]);
                    l.setStroke(c);
                    l.setStrokeWidth(2);
                    l.setMouseTransparent(true);
                    visor.capa.getChildren().add(l);
                }
                case "tachar" -> {
                    Line l = new Line(r[0], r[1] + r[3] / 2, r[0] + r[2], r[1] + r[3] / 2);
                    l.setStroke(c);
                    l.setStrokeWidth(2);
                    l.setMouseTransparent(true);
                    visor.capa.getChildren().add(l);
                }
                case "rectangulo" -> {
                    Rectangle q = new Rectangle(r[0], r[1], r[2], r[3]);
                    q.setFill(Color.TRANSPARENT);
                    q.setStroke(c);
                    q.setStrokeWidth(2);
                    q.setMouseTransparent(true);
                    visor.capa.getChildren().add(q);
                }
                case "texto" -> {
                    Rectangle q = new Rectangle(r[0], r[1], r[2], r[3]);
                    q.setFill(Color.TRANSPARENT);
                    q.setStroke(Color.web("#9aa3b2"));
                    q.getStrokeDashArray().addAll(3.0, 2.0);
                    q.setMouseTransparent(true);
                    Text t = new Text(r[0] + 3, r[1] + 3 + 11 * visor.escala(), a.texto);
                    t.setFill(c);
                    t.setWrappingWidth(Math.max(20, r[2] - 6));
                    t.setStyle("-fx-font-size: " + Math.max(7, 11 * visor.escala()) + "px;");
                    t.setMouseTransparent(true);
                    visor.capa.getChildren().addAll(q, t);
                }
                default -> {
                }
            }
        }
    }

    private void actualizarLista() {
        lista.getItems().clear();
        enLista.clear();
        for (Anot a : anot) {
            if ("reemplazar".equals(a.tipo) || (a.pag != null && a.pag == visor.indice())) {
                lista.getItems().add(a.visible());
                enLista.add(a);
            }
        }
        hojas.refresh();
    }

    private void quitar() {
        int k = lista.getSelectionModel().getSelectedIndex();
        if (k < 0) {
            return;
        }
        antes();
        anot.remove(enLista.get(k));
        dibujarCapa();
        actualizarLista();
    }

    private void deshacer() {
        if (!deshacer.isEmpty()) {
            anot.clear();
            anot.addAll(deshacer.pop());
            dibujarCapa();
            actualizarLista();
        }
    }

    private void guardar() {
        if (anot.isEmpty()) {
            Ui.aviso(this, "Todavía no ha hecho ningún cambio.");
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        File salida = Ui.guardarComo(this, Ui.sugerir(archivo, "anotado"), "PDF", ".pdf", "Guardar el PDF");
        if (salida == null) {
            return;
        }
        if (salida.getAbsoluteFile().equals(archivo.getAbsoluteFile())) {
            Ui.aviso(this, "Elija otro nombre: así el PDF original no se reemplaza.");
            return;
        }
        List<Object> l = new ArrayList<>();
        for (Anot a : anot) {
            Map<String, Object> m = Json.mapa("tipo", a.tipo, "pag", a.pag);
            if (a.rect != null) {
                m.put("rect", a.rect);
            }
            if (a.punto != null) {
                m.put("punto", a.punto);
            }
            if (a.texto != null) {
                m.put("texto", a.texto);
                m.put("tamano", 11);
            }
            if (a.buscar != null) {
                m.put("buscar", a.buscar);
                m.put("nuevo", a.nuevo);
            }
            if (a.color != null && !"nota".equals(a.tipo)) {
                m.put("color", COLORES.get(a.color));
            }
            l.add(m);
        }
        File entrada = archivo;
        String c = clave;
        Ui.enSegundoPlano(this, "Guardando", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar("ayudas.anotar_lista", Json.mapa("ruta", entrada.getAbsolutePath(), "salida",
                        salida.getAbsolutePath(), "anotaciones", l, "clave", c), p);
                m.terminar();
            }
            return salida;
        }, r -> {
            deshacer.clear();
            Ui.terminado(this, r, "PDF guardado", anot.size() + (anot.size() == 1 ? " cambio." : " cambios."));
        }, e -> Ui.error(this, Ui.textoError(e)));
    }

    // ------------------------------------------------------------ para las pruebas
    void resaltarParaPrueba(double[] r) {
        herr.getToggles().get(0).setSelected(true);
        alRect(r);
    }

    int cambiosParaPrueba() {
        return anot.size();
    }
}
