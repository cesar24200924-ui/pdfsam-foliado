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
import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Recortar márgenes viendo la hoja: se dibuja con el ratón la zona que se queda (lo de afuera se ve oscuro). Se puede
 * usar el mismo recorte en todas o en algunas hojas, o quitar los bordes blancos solo (también en carpetas o
 * comprimidos).
 */
class RecortarPanel extends BorderPane {
    private File archivo;
    private String clave;
    private Motor.Previa previa;
    private final Map<Integer, double[]> recortes = new TreeMap<>();
    private final Deque<Map<Integer, double[]>> deshacer = new ArrayDeque<>();
    private final VisorHoja visor = new VisorHoja();
    private final VisorHoja.ListaHojas hojas;
    private final Label lbl = new Label("");
    private final Label lblArchivo = new Label("");
    private final Button btnGuardar;
    private final VBox zona;

    RecortarPanel() {
        Ui.estilo(this);
        Button elegir = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        elegir.setMaxWidth(Double.MAX_VALUE);
        lblArchivo.setWrapText(true);
        lblArchivo.setStyle("-fx-font-weight: bold;");
        Label como = Controles.nota("Dibuje con el ratón, sobre la hoja, la zona que se queda. Lo de afuera se ve "
                + "oscuro: eso es lo que se corta.");
        como.setMinHeight(Region.USE_PREF_SIZE);
        Button todas = Ui.boton("Usar este recorte en todas", UniconsLine.COPY_ALT, () -> copiar(true));
        todas.setMaxWidth(Double.MAX_VALUE);
        todas.setTooltip(HerramientaSimple.ayuda("Copia el recorte de esta hoja a TODAS las hojas del PDF."));
        Button algunas = Ui.boton("Usar este recorte en…", UniconsLine.COPY_ALT, () -> copiar(false));
        algunas.setMaxWidth(Double.MAX_VALUE);
        algunas.setTooltip(HerramientaSimple.ayuda("Copia el recorte de esta hoja a las hojas que usted escriba "
                + "(ej. 1-3, 7)."));
        Button quitar = Ui.boton("Quitar recorte de esta hoja", UniconsLine.TRASH_ALT, this::quitar);
        quitar.setMaxWidth(Double.MAX_VALUE);
        quitar.setTooltip(HerramientaSimple.ayuda("Deja esta hoja entera, sin recortar."));
        Button auto = Ui.boton("Quitar bordes blancos (todas)", UniconsLine.CROP_ALT, this::auto);
        auto.setMaxWidth(Double.MAX_VALUE);
        auto.setTooltip(HerramientaSimple.ayuda("El programa busca en cada hoja dónde hay contenido y corta los "
                + "bordes blancos que sobran (deja un poquito de margen). Después puede revisar y ajustar hoja por "
                + "hoja."));
        Button lote = Ui.boton("Quitar bordes en carpeta o comprimido", UniconsLine.FOLDER, () -> {
        });
        lote.setMaxWidth(Double.MAX_VALUE);
        lote.setTooltip(HerramientaSimple.ayuda("Quita los bordes blancos de TODOS los PDF de una carpeta (con sus "
                + "subcarpetas) o de un comprimido (ZIP, RAR, 7z...), sin verlos uno por uno."));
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
        lbl.setWrapText(true);
        VBox izqC = new VBox(8, elegir, lblArchivo, Controles.titulo("Cómo recortar"), como, todas, algunas, quitar,
                Controles.titulo("Automático"), auto, lote, lbl);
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
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-recortar"));
        manual.setMaxWidth(Double.MAX_VALUE);
        VBox abajo = new VBox(6, des, btnGuardar, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(s, abajo);
        izq.setPrefWidth(290);
        izq.setMinWidth(250);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        hojas = new VisorHoja.ListaHojas(this::irA);
        hojas.marca = i -> recortes.containsKey(i) ? "✂" : "";
        hojas.getStyleClass().addAll(Style.CONTAINER.css());
        setRight(hojas);

        visor.modo = "rect";
        visor.alRect = r -> {
            antes();
            recortes.put(visor.indice(), r);
            dibujarCapa();
            contar();
        };
        visor.alRedibujar = this::dibujarCapa;
        visor.alSoltarArchivos(this::recibir);
        Label z1 = new Label("Arrastre aquí el PDF a recortar");
        z1.setStyle("-fx-font-size: 1.25em; -fx-font-weight: bold;");
        zona = new VBox(10, z1, new Label("Luego dibuje la zona que se queda."),
                Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir));
        zona.setAlignment(Pos.CENTER);
        zona.setPadding(new Insets(30));
        zona.setMaxSize(520, 200);
        zona.getStyleClass().add("foliado-zona");
        StackPane centro = new StackPane(visor, zona);
        setCenter(centro);
        BorderPane.setMargin(centro, new Insets(0, 4, 0, 4));
        contar();
    }

    private void elegir() {
        List<File> f = Ui.elegirPdfs(this, false);
        if (f != null && !f.isEmpty()) {
            recibir(f);
        }
    }

    void recibir(List<File> rutas) {
        if (rutas.size() == 1 && (rutas.get(0).isDirectory() || Comprimidos.es(rutas.get(0).getName()))) {
            if (Ui.pregunta(this, "¿Quitar los bordes blancos de todos los PDF de \"" + rutas.get(0).getName()
                    + "\"?", "Recortar márgenes")) {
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
            previa = p;
            archivo = pdf;
            clave = c;
            recortes.clear();
            deshacer.clear();
            zona.setVisible(false);
            lblArchivo.setText(pdf.getName() + "  ·  " + p.hojas() + (p.hojas() == 1 ? " hoja" : " hojas"));
            hojas.poner(p);
            visor.poner(p, 0);
            hojas.elegir(0);
            btnGuardar.setDisable(false);
            contar();
        } catch (Exception e) {
            Ui.error(this, Ui.textoError(e));
        }
    }

    private void irA(int i) {
        if (previa != null) {
            visor.poner(previa, i);
            contar();
        }
    }

    private void dibujarCapa() {
        visor.capa.getChildren().clear();
        double[] r = recortes.get(visor.indice());
        if (r == null || previa == null) {
            return;
        }
        double[] t = visor.tamano();
        double[] todo = visor.rectPantalla(new double[] { 0, 0, t[0], t[1] });
        double[] q = visor.rectPantalla(r);
        double X1 = todo[2], Y1 = todo[3];
        double x0 = q[0], y0 = q[1], x1 = q[0] + q[2], y1 = q[1] + q[3];
        double[][] zonas = { { 0, 0, X1, y0 }, { 0, y1, X1, Y1 - y1 }, { 0, y0, x0, y1 - y0 },
                { x1, y0, X1 - x1, y1 - y0 } };
        for (double[] z : zonas) {
            Rectangle osc = new Rectangle(z[0], z[1], Math.max(0, z[2]), Math.max(0, z[3]));
            osc.setFill(Color.web("#1f2937", 0.55));
            osc.setMouseTransparent(true);
            visor.capa.getChildren().add(osc);
        }
        Rectangle borde = new Rectangle(x0, y0, q[2], q[3]);
        borde.setFill(Color.TRANSPARENT);
        borde.setStroke(Color.web("#2b7de9"));
        borde.setStrokeWidth(2);
        borde.setMouseTransparent(true);
        visor.capa.getChildren().add(borde);
    }

    private void antes() {
        Map<Integer, double[]> copia = new TreeMap<>();
        recortes.forEach((k, v) -> copia.put(k, v.clone()));
        deshacer.push(copia);
    }

    private void copiar(boolean todas) {
        double[] r = recortes.get(visor.indice());
        if (r == null) {
            Ui.aviso(this, "Primero dibuje el recorte en esta hoja.");
            return;
        }
        List<Integer> paginas;
        if (todas) {
            paginas = new ArrayList<>();
            for (int i = 0; i < previa.hojas(); i++) {
                paginas.add(i);
            }
        } else {
            String t = Ui.pedirTexto(this, "¿En qué hojas? (ej. 1-3, 7)", "Usar este recorte en…", "");
            if (t == null) {
                return;
            }
            try {
                paginas = Motor.listaPaginas(t, previa.hojas());
            } catch (IllegalArgumentException e) {
                Ui.aviso(this, e.getMessage());
                return;
            }
        }
        antes();
        for (int p : paginas) {
            recortes.put(p, r.clone());
        }
        contar();
    }

    private void quitar() {
        if (recortes.containsKey(visor.indice())) {
            antes();
            recortes.remove(visor.indice());
            dibujarCapa();
            contar();
        }
    }

    private void auto() {
        if (archivo == null) {
            Ui.aviso(this, "Primero elija el PDF.");
            return;
        }
        File entrada = archivo;
        String c = clave;
        Ui.enSegundoPlano(this, "Buscando los bordes blancos", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                Object r = m.llamar("ayudas.margenes_todas", Json.mapa("ruta", entrada.getAbsolutePath(), "clave", c),
                        p);
                m.terminar();
                return r;
            }
        }, r -> {
            antes();
            List<Object> lista = Json.comoLista(r);
            for (int i = 0; i < lista.size(); i++) {
                List<Object> q = Json.comoLista(lista.get(i));
                if (q.size() == 4) {
                    recortes.put(i, new double[] { Json.numero(q.get(0), 0), Json.numero(q.get(1), 0),
                            Json.numero(q.get(2), 0), Json.numero(q.get(3), 0) });
                }
            }
            dibujarCapa();
            contar();
        }, e -> Ui.error(this, Ui.textoError(e)));
    }

    private void deshacer() {
        if (!deshacer.isEmpty()) {
            recortes.clear();
            recortes.putAll(deshacer.pop());
            dibujarCapa();
            contar();
        }
    }

    private void contar() {
        lbl.setText("Hojas con recorte: " + recortes.size() + " de " + (previa == null ? 0 : previa.hojas()));
        hojas.refresh();
    }

    private void guardar() {
        if (recortes.isEmpty()) {
            Ui.aviso(this, "Todavía no ha dibujado ningún recorte.");
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        File salida = Ui.guardarComo(this, Ui.sugerir(archivo, "recortado"), "PDF", ".pdf", "Guardar el PDF recortado");
        if (salida == null) {
            return;
        }
        if (salida.getAbsoluteFile().equals(archivo.getAbsoluteFile())) {
            Ui.aviso(this, "Elija otro nombre: así el PDF original no se reemplaza.");
            return;
        }
        List<Object> lista = new ArrayList<>();
        recortes.forEach((k, v) -> lista.add(List.of(k, v[0], v[1], v[2], v[3])));
        File entrada = archivo;
        String c = clave;
        Ui.enSegundoPlano(this, "Guardando", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar("ayudas.recortar_lista", Json.mapa("ruta", entrada.getAbsolutePath(), "salida",
                        salida.getAbsolutePath(), "lista", lista, "clave", c), p);
                m.terminar();
            }
            return salida;
        }, r -> {
            deshacer.clear();
            Ui.terminado(this, r, "PDF recortado", recortes.size() + (recortes.size() == 1 ? " hoja recortada." :
                    " hojas recortadas."));
        }, e -> Ui.error(this, Ui.textoError(e)));
    }

    private void lote(File origen) {
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        Lote.Operacion op = (entrada, salida, c) -> MotorExtra.compartido("lote").llamar("motor_pdf.recortar",
                Json.mapa("ruta", entrada.getAbsolutePath(), "salida", salida.getAbsolutePath(), "auto", true,
                        "clave", c), null);
        LoteUi.procesar(this, origen, op, "recortado", "Recortar márgenes", null);
    }

    // ------------------------------------------------------------ para las pruebas
    void recortePrueba(double[] r) {
        recortes.put(visor.indice(), r);
        dibujarCapa();
        contar();
    }

    Map<Integer, double[]> recortesParaPrueba() {
        return recortes;
    }
}
