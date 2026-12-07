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
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Propiedades: ver y cambiar los datos del PDF (título, autor, asunto...) y borrar los datos ocultos antes de
 * enviarlo. La limpieza también funciona para carpetas y comprimidos.
 */
class PropiedadesPanel extends BorderPane {
    private static final String[][] NOMBRES = { { "title", "Título" }, { "author", "Autor" },
            { "subject", "Asunto" }, { "keywords", "Palabras clave" }, { "creator", "Programa que lo creó" },
            { "producer", "Programa que lo guardó" } };
    private static final String[] AYUDAS = { "El título que muestran los visores de PDF (arriba, en la ventana).",
            "Quién hizo el documento.", "De qué trata el documento.",
            "Palabras para encontrarlo en búsquedas, separadas por comas.",
            "El programa con que se hizo el documento original (Word, el escáner...).",
            "El programa que guardó el PDF." };

    private File archivo;
    private String clave;
    private final Map<String, TextField> campos = new LinkedHashMap<>();
    private final GridPane info = new GridPane();
    private final Label lblArchivo = new Label("Elija un PDF o arrástrelo aquí.");
    private final Button btnGuardar, btnLimpiar;

    PropiedadesPanel() {
        Ui.estilo(this);
        Button elegir = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        Button lote = Ui.boton("Limpiar carpeta o comprimido", UniconsLine.FOLDER, () -> {
        });
        lote.setTooltip(HerramientaSimple.ayuda("Borra los datos ocultos de TODOS los PDF de una carpeta (con sus "
                + "subcarpetas) o de un comprimido (ZIP, RAR, 7z...)."));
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
        VBox izq = new VBox(6, new HBox(6, elegir, lote), lblArchivo, Controles.titulo("Datos que se pueden cambiar"));
        for (int i = 0; i < NOMBRES.length; i++) {
            TextField t = Ui.campo("");
            t.setTooltip(HerramientaSimple.ayuda(AYUDAS[i]));
            t.setDisable(true);
            campos.put(NOMBRES[i][0], t);
            Label l = new Label(NOMBRES[i][1]);
            l.setStyle("-fx-font-size: 0.92em;");
            izq.getChildren().addAll(l, t);
        }
        btnGuardar = Ui.boton("Guardar cambios", UniconsLine.SAVE, this::guardar);
        btnGuardar.getStyleClass().addAll("footer-button", "run-button");
        btnGuardar.setDisable(true);
        btnGuardar.setTooltip(HerramientaSimple.ayuda("Guarda un PDF nuevo con estos datos. Las hojas no cambian."));
        btnLimpiar = Ui.boton("Limpiar datos ocultos", UniconsLine.BRUSH_ALT, this::limpiar);
        btnLimpiar.setDisable(true);
        btnLimpiar.setTooltip(HerramientaSimple.ayuda("Guarda un PDF nuevo sin autor, programas, fechas, adjuntos "
                + "escondidos ni código. Lo que se ve en las hojas no cambia."));
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-propiedades"));
        izq.getChildren().add(new HBox(6, btnGuardar, btnLimpiar, manual));
        izq.setPadding(new Insets(14));
        izq.getStyleClass().addAll(Style.CONTAINER.css());

        info.setHgap(14);
        info.setVgap(6);
        Label nota = new Label("\"Limpiar datos ocultos\" borra autor, programas, fechas, adjuntos escondidos y código "
                + "del PDF. Lo que se ve en las hojas no cambia. Útil antes de enviar un documento.");
        nota.setWrapText(true);
        nota.setMinHeight(Region.USE_PREF_SIZE);
        nota.setStyle("-fx-background-color: rgba(43,125,233,0.14); -fx-padding: 8; -fx-background-radius: 6;");
        VBox der = new VBox(10, Controles.titulo("Información del archivo"), info, nota);
        der.setPadding(new Insets(14));
        der.getStyleClass().addAll(Style.CONTAINER.css());
        HBox.setHgrow(izq, Priority.ALWAYS);
        HBox.setHgrow(der, Priority.ALWAYS);
        izq.setPrefWidth(480);
        der.setPrefWidth(480);
        HBox fila = new HBox(10, izq, der);
        fila.setPadding(new Insets(10));
        ScrollPane s = new ScrollPane(fila);
        s.setFitToWidth(true);
        setCenter(s);
        for (Node n : List.of(s, fila, izq, der)) {
            n.setOnDragOver(e -> {
                if (e.getDragboard().hasFiles()) {
                    e.acceptTransferModes(TransferMode.COPY);
                    e.consume();
                }
            });
            n.setOnDragDropped(e -> {
                if (e.getDragboard().hasFiles()) {
                    List<File> f = List.copyOf(e.getDragboard().getFiles());
                    javafx.application.Platform.runLater(() -> recibir(f));
                    e.setDropCompleted(true);
                    e.consume();
                }
            });
        }
    }

    private void elegir() {
        List<File> f = Ui.elegirPdfs(this, false);
        if (f != null && !f.isEmpty()) {
            recibir(f);
        }
    }

    /** "D:20250314103000-06'00'" -> "14/03/2025 10:30" */
    static String fecha(String valor) {
        String v = valor == null ? "" : valor.replace("D:", "");
        if (v.length() >= 12 && v.substring(0, 12).chars().allMatch(Character::isDigit)) {
            return v.substring(6, 8) + "/" + v.substring(4, 6) + "/" + v.substring(0, 4) + " " + v.substring(8, 10)
                    + ":" + v.substring(10, 12);
        }
        return valor == null || valor.isBlank() ? "—" : valor;
    }

    void recibir(List<File> rutas) {
        if (rutas.size() == 1 && (rutas.get(0).isDirectory() || Comprimidos.es(rutas.get(0).getName()))) {
            if (Ui.pregunta(this, "¿Borrar los datos ocultos de todos los PDF de \"" + rutas.get(0).getName() + "\"?",
                    "Limpiar datos ocultos")) {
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
        Ui.enSegundoPlano(this, "Leyendo el PDF", false, p -> MotorExtra.consultar("motor_pdf.leer_propiedades",
                Json.mapa("ruta", pdf.getAbsolutePath(), "clave", k)), r -> mostrar(pdf, k, Json.comoMapa(r)),
                e -> Ui.error(this, Ui.textoError(e)));
    }

    private void mostrar(File pdf, String c, Map<String, Object> d) {
        archivo = pdf;
        clave = c;
        lblArchivo.setText(pdf.getName());
        campos.forEach((k, t) -> {
            t.setText(Json.texto(d.get(k)));
            t.setDisable(false);
        });
        info.getChildren().clear();
        String[][] filas = { { "Archivo", pdf.getName() }, { "Hojas", Json.texto(d.get("hojas")) },
                { "Peso", Dividir.textoPeso(Json.entero(d.get("peso"), 0)) }, { "Versión", Json.texto(d.get("version")) },
                { "Creado", fecha(Json.texto(d.get("creationDate"))) },
                { "Modificado", fecha(Json.texto(d.get("modDate"))) },
                { "Contraseña / cifrado", Json.texto(d.get("cifrado")).isBlank() ? "No" : Json.texto(d.get("cifrado")) },
                { "Archivos adjuntos ocultos", Json.texto(d.get("adjuntos")) },
                { "Tiene código (JavaScript)", Json.si(d.get("javascript")) ? "Sí" : "No" } };
        for (int i = 0; i < filas.length; i++) {
            Label a = new Label(filas[i][0]);
            a.setOpacity(0.75);
            Label b = new Label(filas[i][1]);
            b.setStyle("-fx-font-weight: bold;");
            b.setWrapText(true);
            info.add(a, 0, i);
            info.add(b, 1, i);
        }
        btnGuardar.setDisable(false);
        btnLimpiar.setDisable(false);
    }

    private void guardar() {
        File salida = Ui.guardarComo(this, Ui.sugerir(archivo, "editado"), "PDF", ".pdf", "Guardar el PDF");
        if (salida == null || mismo(salida)) {
            return;
        }
        Map<String, Object> valores = new LinkedHashMap<>();
        campos.forEach((k, t) -> valores.put(k, t.getText()));
        trabajo("Guardando", "motor_pdf.guardar_propiedades", Json.mapa("ruta", archivo.getAbsolutePath(), "salida",
                salida.getAbsolutePath(), "valores", valores, "clave", clave), salida, "Propiedades guardadas");
    }

    private void limpiar() {
        File salida = Ui.guardarComo(this, Ui.sugerir(archivo, "limpio"), "PDF", ".pdf", "Guardar el PDF limpio");
        if (salida == null || mismo(salida)) {
            return;
        }
        trabajo("Limpiando", "motor_pdf.limpiar_datos_ocultos", Json.mapa("ruta", archivo.getAbsolutePath(), "salida",
                salida.getAbsolutePath(), "clave", clave), salida, "Datos ocultos borrados");
    }

    private boolean mismo(File salida) {
        if (salida.getAbsoluteFile().equals(archivo.getAbsoluteFile())) {
            Ui.aviso(this, "Elija otro nombre: así el PDF original no se reemplaza.");
            return true;
        }
        return false;
    }

    private void trabajo(String titulo, String fn, Map<String, Object> args, File salida, String listo) {
        Ui.enSegundoPlano(this, titulo, true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar(fn, args, p);
                m.terminar();
            }
            return salida;
        }, r -> Ui.terminado(this, r, listo, null), e -> Ui.error(this, Ui.textoError(e)));
    }

    private void lote(File origen) {
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        Lote.Operacion op = (entrada, salida, c) -> MotorExtra.compartido("lote").llamar(
                "motor_pdf.limpiar_datos_ocultos", Json.mapa("ruta", entrada.getAbsolutePath(), "salida",
                        salida.getAbsolutePath(), "clave", c), null);
        LoteUi.procesar(this, origen, op, "limpio", "Limpiar datos ocultos", null);
    }

    // ------------------------------------------------------------ para las pruebas
    String campoParaPrueba(String k) {
        return campos.get(k).getText();
    }
}
