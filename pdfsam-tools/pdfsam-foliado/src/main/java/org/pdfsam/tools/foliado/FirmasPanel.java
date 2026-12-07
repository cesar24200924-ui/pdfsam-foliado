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
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Firmas y sellos: se elige una imagen (firma escaneada, sello) de "Mis firmas y sellos" y se pone sobre la hoja con
 * un clic. Arrastrar: moverla. Esquina azul: cambiar el tamaño. Supr: quitarla. Se puede repetir en todas las hojas o
 * en las que se elijan. Las firmas quedan guardadas para la próxima vez.
 */
class FirmasPanel extends BorderPane {

    static File carpetaFirmas() {
        File c = new File(System.getProperty("user.home"), ".pdfsam-foliado" + File.separator + "Firmas");
        c.mkdirs();
        return c;
    }

    /** Una firma puesta en una hoja: hoja, rectángulo en puntos (como se ve) y la imagen. */
    private static final class Colocacion {
        int pag;
        double[] rect;
        File imagen;

        Colocacion(int pag, double[] rect, File imagen) {
            this.pag = pag;
            this.rect = rect;
            this.imagen = imagen;
        }

        Colocacion copia() {
            return new Colocacion(pag, rect.clone(), imagen);
        }
    }

    private File archivo;
    private String clave;
    private Motor.Previa previa;
    private final List<Colocacion> colocaciones = new ArrayList<>();
    private final Deque<List<Colocacion>> deshacer = new ArrayDeque<>();
    private File elegida;
    private Colocacion sel;
    private String accion;
    private double sx, sy;
    private double[] rectInicial;
    private final Map<File, Image> fotos = new HashMap<>();

    private final VisorHoja visor = new VisorHoja();
    private final VisorHoja.ListaHojas hojas;
    private final VBox biblioteca = new VBox(4);
    private final CheckBox quitarFondo = new CheckBox("Quitar el fondo blanco");
    private final Label lblCuenta = new Label("");
    private final Label lblArchivo = new Label("");
    private final Label estado = new Label("");
    private final Button btnGuardar;
    private final VBox zona;

    FirmasPanel() {
        Ui.estilo(this);
        Button elegirPdf = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        elegirPdf.setMaxWidth(Double.MAX_VALUE);
        lblArchivo.setWrapText(true);
        lblArchivo.setStyle("-fx-font-weight: bold;");
        Button agregar = Ui.boton("Agregar imagen", UniconsLine.IMAGE_PLUS, this::agregarFirma);
        agregar.setMaxWidth(Double.MAX_VALUE);
        agregar.setTooltip(HerramientaSimple.ayuda("Elija la imagen de su firma o de un sello (PNG, JPG...). Queda "
                + "guardada en \"Mis firmas y sellos\" para la próxima vez. Lo ideal: una foto o escaneo de la firma "
                + "en papel blanco, recortada."));
        quitarFondo.setSelected(true);
        quitarFondo.setTooltip(HerramientaSimple.ayuda("Hace transparente el blanco de la imagen, así la firma queda "
                + "encima del texto sin un recuadro blanco. Quítele la marca si el sello tiene partes blancas que "
                + "deben verse."));
        Label ayudaUso = new Label("1. Toque una firma.\n2. Haga clic en la hoja donde va.\n3. Arrástrela para "
                + "moverla; use la esquina azul para el tamaño.\nSupr = quitar.");
        ayudaUso.setWrapText(true);
        ayudaUso.setMinHeight(Region.USE_PREF_SIZE);
        ayudaUso.setStyle("-fx-background-color: rgba(43,125,233,0.14); -fx-padding: 8; -fx-background-radius: 6;");
        estado.setWrapText(true);
        estado.setMinHeight(Region.USE_PREF_SIZE);
        estado.getStyleClass().add("foliado-acento");
        VBox izqC = new VBox(8, elegirPdf, lblArchivo, Controles.titulo("Mis firmas y sellos"), agregar, quitarFondo,
                biblioteca, ayudaUso, estado);
        izqC.setPadding(new Insets(10));
        ScrollPane s = new ScrollPane(izqC);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(s, Priority.ALWAYS);
        btnGuardar = Ui.boton("Guardar PDF", UniconsLine.SAVE, this::guardar);
        btnGuardar.getStyleClass().addAll("footer-button", "run-button");
        btnGuardar.setMaxWidth(Double.MAX_VALUE);
        btnGuardar.setDisable(true);
        btnGuardar.setTooltip(HerramientaSimple.ayuda("Guarda un PDF nuevo con las firmas puestas. El original no se "
                + "toca."));
        Button des = Ui.boton("Deshacer", UniconsLine.REDO, this::deshacer);
        des.getGraphic().setScaleX(-1);
        des.setMaxWidth(Double.MAX_VALUE);
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-firmas"));
        manual.setMaxWidth(Double.MAX_VALUE);
        VBox abajo = new VBox(6, des, btnGuardar, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(s, abajo);
        izq.setPrefWidth(290);
        izq.setMinWidth(250);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        // derecha: la firma elegida y las hojas
        Button todas = Ui.boton("Poner en todas las hojas", UniconsLine.COPY_ALT, () -> repetir(true));
        todas.setMaxWidth(Double.MAX_VALUE);
        todas.setTooltip(HerramientaSimple.ayuda("Pone la firma elegida (con borde punteado) en el mismo lugar y "
                + "tamaño en TODAS las hojas."));
        Button algunas = Ui.boton("Poner en las hojas…", UniconsLine.COPY_ALT, () -> repetir(false));
        algunas.setMaxWidth(Double.MAX_VALUE);
        algunas.setTooltip(HerramientaSimple.ayuda("Pone la firma elegida en las hojas que usted escriba (ej. 1-3, 7)."));
        Button quitar = Ui.boton("Quitar", UniconsLine.TRASH_ALT, this::quitarSel);
        quitar.setMaxWidth(Double.MAX_VALUE);
        quitar.setTooltip(HerramientaSimple.ayuda("Quita la firma elegida de esta hoja (también con la tecla Supr)."));
        lblCuenta.setWrapText(true);
        hojas = new VisorHoja.ListaHojas(this::irA);
        hojas.marca = i -> {
            long n = colocaciones.stream().filter(c -> c.pag == i).count();
            return n > 0 ? "✎ " + n : "";
        };
        VBox.setVgrow(hojas, Priority.ALWAYS);
        VBox der = new VBox(6, Controles.titulo("Firma seleccionada"), todas, algunas, quitar, lblCuenta, hojas);
        der.setPadding(new Insets(8));
        der.setPrefWidth(230);
        der.setMinWidth(210);
        der.getStyleClass().addAll(Style.CONTAINER.css());
        setRight(der);

        // centro
        visor.modo = "libre";
        visor.alRedibujar = this::dibujarCapa;
        visor.capa.setOnMousePressed(this::presionar);
        visor.capa.setOnMouseDragged(this::mover);
        visor.capa.setOnMouseReleased(e -> accion = null);
        visor.setFocusTraversable(true);
        visor.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE) {
                quitarSel();
            }
        });
        visor.alSoltarArchivos(this::recibir);
        Label z1 = new Label("Arrastre aquí el PDF a firmar");
        z1.setStyle("-fx-font-size: 1.25em; -fx-font-weight: bold;");
        zona = new VBox(10, z1, new Label("Luego elija la firma y haga clic en la hoja."),
                Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir));
        zona.setAlignment(Pos.CENTER);
        zona.setPadding(new Insets(30));
        zona.setMaxSize(520, 200);
        zona.getStyleClass().add("foliado-zona");
        StackPane centro = new StackPane(visor, zona);
        setCenter(centro);
        BorderPane.setMargin(centro, new Insets(0, 4, 0, 4));
        cargarBiblioteca();
        contar();
    }

    // ------------------------------------------------------------ biblioteca
    private void cargarBiblioteca() {
        biblioteca.getChildren().clear();
        File[] lista = carpetaFirmas().listFiles((d, n) -> n.toLowerCase().endsWith(".png"));
        if (lista == null || lista.length == 0) {
            biblioteca.getChildren().add(Controles.nota("Todavía no tiene firmas. Agregue una imagen (PNG o JPG)."));
            return;
        }
        Arrays.sort(lista);
        for (File f : lista) {
            ImageView iv = new ImageView(foto(f));
            iv.setPreserveRatio(true);
            iv.setFitWidth(190);
            iv.setFitHeight(60);
            StackPane fondo = new StackPane(iv);
            fondo.setStyle("-fx-background-color: white; -fx-padding: 4;");
            Button x = Ui.boton("✕", () -> borrarFirma(f));
            x.setTooltip(HerramientaSimple.ayuda("Quita esta firma de su lista (no se quita de los PDF ya guardados)."));
            HBox fila = new HBox(6, fondo, x);
            fila.setAlignment(Pos.CENTER_LEFT);
            boolean es = f.equals(elegida);
            fila.setStyle("-fx-border-color: " + (es ? "#2b7de9" : "rgba(127,127,127,0.35)") + "; -fx-border-width: "
                    + (es ? 3 : 1) + "; -fx-border-radius: 4; -fx-padding: 3; -fx-cursor: hand;");
            fila.setOnMouseClicked(e -> {
                elegida = f;
                cargarBiblioteca();
                estado.setText("Ahora haga clic en la hoja donde va la firma.");
            });
            biblioteca.getChildren().add(fila);
        }
    }

    private Image foto(File f) {
        return fotos.computeIfAbsent(f, k -> new Image(k.toURI().toString()));
    }

    private void agregarFirma() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Elegir imagen de firma o sello");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Imágenes", "*.png", "*.jpg", "*.jpeg", "*.bmp",
                "*.gif", "*.webp", "*.PNG", "*.JPG", "*.JPEG"));
        List<File> r = fc.showOpenMultipleDialog(Ui.ventana(this));
        if (r == null || r.isEmpty()) {
            return;
        }
        boolean fondo = quitarFondo.isSelected();
        Ui.enSegundoPlano(this, "Preparando la firma", false, p -> {
            File ultima = null;
            for (File f : r) {
                String png = Json.texto(MotorExtra.consultar("motor_pdf.preparar_firma",
                        Json.mapa("ruta_imagen", f.getAbsolutePath(), "quitar_fondo", fondo)));
                File destino = Lote.nombreLibre(new File(carpetaFirmas(), Motor.sinExtension(f.getName()) + ".png")
                        .toPath()).toFile();
                Files.copy(new File(png).toPath(), destino.toPath(), StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(new File(png).toPath());
                ultima = destino;
            }
            return ultima;
        }, u -> {
            elegida = u;
            cargarBiblioteca();
            estado.setText("Ahora haga clic en la hoja donde va la firma.");
        }, e -> Ui.error(this, Ui.textoError(e)));
    }

    private void borrarFirma(File f) {
        if (Ui.pregunta(this, "¿Quitar esta firma de su lista? (No se quita de los PDF ya guardados)", "Mis firmas")) {
            try {
                Files.deleteIfExists(f.toPath());
            } catch (IOException e) {
                // nada
            }
            fotos.remove(f);
            if (f.equals(elegida)) {
                elegida = null;
            }
            cargarBiblioteca();
        }
    }

    // ------------------------------------------------------------ PDF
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
            if (previa != null) {
                Motor.Previa vieja = previa;
                new Thread(() -> {
                    try {
                        vieja.close();
                    } catch (Exception e) {
                        // nada
                    }
                }).start();
            }
            previa = p;
            archivo = pdf;
            clave = c;
            colocaciones.clear();
            deshacer.clear();
            sel = null;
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
        if (previa == null) {
            return;
        }
        sel = null;
        visor.poner(previa, i);
        contar();
    }

    // ------------------------------------------------------------ dibujo
    private void dibujarCapa() {
        visor.capa.getChildren().clear();
        if (previa == null) {
            return;
        }
        for (Colocacion c : colocaciones) {
            if (c.pag != visor.indice()) {
                continue;
            }
            double[] r = visor.rectPantalla(c.rect);
            ImageView iv = new ImageView(foto(c.imagen));
            iv.setPreserveRatio(true);
            iv.setFitWidth(Math.max(4, r[2]));
            iv.setFitHeight(Math.max(4, r[3]));
            iv.setLayoutX(r[0]);
            iv.setLayoutY(r[1]);
            iv.setMouseTransparent(true);
            visor.capa.getChildren().add(iv);
            if (c == sel) {
                Rectangle borde = new Rectangle(r[0], r[1], r[2], r[3]);
                borde.setFill(Color.TRANSPARENT);
                borde.setStroke(Color.web("#2b7de9"));
                borde.setStrokeWidth(2);
                borde.getStrokeDashArray().addAll(5.0, 4.0);
                borde.setMouseTransparent(true);
                Rectangle esquina = new Rectangle(r[0] + r[2] - 7, r[1] + r[3] - 7, 14, 14);
                esquina.setFill(Color.web("#2b7de9"));
                esquina.setStroke(Color.WHITE);
                esquina.setMouseTransparent(true);
                visor.capa.getChildren().addAll(borde, esquina);
            }
        }
    }

    private Colocacion en(double px, double py) {
        for (int k = colocaciones.size() - 1; k >= 0; k--) {
            Colocacion c = colocaciones.get(k);
            if (c.pag == visor.indice() && px >= c.rect[0] && px <= c.rect[2] && py >= c.rect[1] && py <= c.rect[3]) {
                return c;
            }
        }
        return null;
    }

    private void antes() {
        List<Colocacion> copia = new ArrayList<>();
        colocaciones.forEach(c -> copia.add(c.copia()));
        deshacer.push(copia);
    }

    private void presionar(MouseEvent e) {
        if (previa == null || e.getButton() != MouseButton.PRIMARY) {
            return;
        }
        visor.requestFocus();
        double[] p = visor.aPuntos(e.getX(), e.getY());
        if (sel != null && sel.pag == visor.indice()) {
            double tol = 10 / visor.escala();
            if (Math.abs(p[0] - sel.rect[2]) < tol && Math.abs(p[1] - sel.rect[3]) < tol) {
                antes();
                accion = "tamano";
                sx = p[0];
                sy = p[1];
                rectInicial = sel.rect.clone();
                return;
            }
        }
        Colocacion c = en(p[0], p[1]);
        if (c != null) {
            sel = c;
            antes();
            accion = "mover";
            sx = p[0];
            sy = p[1];
            rectInicial = c.rect.clone();
            dibujarCapa();
            return;
        }
        if (elegida == null) {
            estado.setText("Primero toque una firma de su lista (a la izquierda).");
            return;
        }
        Image img = foto(elegida);
        double ancho = 150;
        double alto = ancho * img.getHeight() / Math.max(1, img.getWidth());
        antes();
        Colocacion nueva = new Colocacion(visor.indice(), new double[] { p[0] - ancho / 2, p[1] - alto / 2,
                p[0] + ancho / 2, p[1] + alto / 2 }, elegida);
        colocaciones.add(nueva);
        sel = nueva;
        dibujarCapa();
        contar();
    }

    private void mover(MouseEvent e) {
        if (accion == null || sel == null) {
            return;
        }
        double[] p = visor.aPuntos(e.getX(), e.getY());
        double[] r = rectInicial;
        if ("mover".equals(accion)) {
            double dx = p[0] - sx, dy = p[1] - sy;
            sel.rect = new double[] { r[0] + dx, r[1] + dy, r[2] + dx, r[3] + dy };
        } else {
            double proporcion = (r[3] - r[1]) / Math.max(1, r[2] - r[0]);
            double nuevo = Math.max(20, p[0] - r[0]);
            sel.rect = new double[] { r[0], r[1], r[0] + nuevo, r[1] + nuevo * proporcion };
        }
        dibujarCapa();
    }

    private void quitarSel() {
        if (sel != null) {
            antes();
            colocaciones.remove(sel);
            sel = null;
            dibujarCapa();
            contar();
        }
    }

    private void repetir(boolean todas) {
        if (sel == null) {
            Ui.aviso(this, "Primero ponga una firma en la hoja y selecciónela.");
            return;
        }
        List<Integer> paginas;
        if (todas) {
            paginas = new ArrayList<>();
            for (int i = 0; i < previa.hojas(); i++) {
                paginas.add(i);
            }
        } else {
            String t = Ui.pedirTexto(this, "¿En qué hojas? (ej. 1-3, 7)", "Poner en las hojas", "");
            if (t == null) {
                return;
            }
            try {
                paginas = Motor.listaPaginas(t, previa.hojas());
            } catch (IllegalArgumentException ex) {
                Ui.aviso(this, ex.getMessage());
                return;
            }
        }
        antes();
        for (int p : paginas) {
            if (p != sel.pag) {
                colocaciones.add(new Colocacion(p, sel.rect.clone(), sel.imagen));
            }
        }
        contar();
        estado.setText("Firma puesta en " + colocaciones.stream().map(c -> c.pag).distinct().count() + " hojas.");
    }

    private void deshacer() {
        if (!deshacer.isEmpty()) {
            colocaciones.clear();
            colocaciones.addAll(deshacer.pop());
            sel = null;
            dibujarCapa();
            contar();
        }
    }

    private void contar() {
        long aqui = colocaciones.stream().filter(c -> c.pag == visor.indice()).count();
        lblCuenta.setText("En esta hoja: " + aqui + " · En total: " + colocaciones.size());
        hojas.refresh();
    }

    // ------------------------------------------------------------ guardar
    private void guardar() {
        if (colocaciones.isEmpty()) {
            Ui.aviso(this, "Todavía no ha puesto ninguna firma.");
            return;
        }
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            Ui.error(this, falta);
            return;
        }
        File salida = Ui.guardarComo(this, Ui.sugerir(archivo, "firmado"), "PDF", ".pdf", "Guardar el PDF firmado");
        if (salida == null) {
            return;
        }
        if (salida.getAbsoluteFile().equals(archivo.getAbsoluteFile())) {
            Ui.aviso(this, "Elija otro nombre: así el PDF original no se reemplaza.");
            return;
        }
        List<Object> cols = new ArrayList<>();
        for (Colocacion c : colocaciones) {
            cols.add(Json.mapa("pag", c.pag, "rect", c.rect, "imagen", c.imagen.getAbsolutePath()));
        }
        File entrada = archivo;
        String k = clave;
        Ui.enSegundoPlano(this, "Guardando", true, p -> {
            try (MotorExtra m = MotorExtra.abrir()) {
                m.llamar("motor_pdf.estampar_imagenes", Json.mapa("ruta", entrada.getAbsolutePath(), "salida",
                        salida.getAbsolutePath(), "colocaciones", cols, "clave", k), p);
                m.terminar();
            }
            return salida;
        }, r -> {
            deshacer.clear();
            Ui.terminado(this, r, "PDF firmado", colocaciones.size() + (colocaciones.size() == 1 ? " firma puesta." :
                    " firmas puestas."));
        }, e -> Ui.error(this, Ui.textoError(e)));
    }

    // ------------------------------------------------------------ para las pruebas
    void ponerParaPrueba(File firma, double x, double y) {
        elegida = firma;
        Image img = foto(firma);
        double ancho = 150, alto = ancho * img.getHeight() / Math.max(1, img.getWidth());
        colocaciones.add(new Colocacion(visor.indice(), new double[] { x, y, x + ancho, y + alto }, firma));
        sel = colocaciones.get(colocaciones.size() - 1);
        dibujarCapa();
        contar();
    }
}
