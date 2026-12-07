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
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.model.ui.SetActiveContentItemRequest;
import org.pdfsam.ui.components.support.Style;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.pdfsam.eventstudio.StaticStudio.eventStudio;

/**
 * Leer en voz alta: abre un PDF, lo lee con las voces de Windows, marca en amarillo el trozo que suena y puede
 * guardar el audio como MP3 (uno solo o uno por página).
 */
class LeerPanel extends BorderPane {
    private static final String[][] MODOS = { { "pagina", "Página actual" }, { "desde", "Desde esta página" },
            { "todo", "Todo el documento" } };
    private static final String[][] VELOCIDADES = { { "Lenta", "0.8" }, { "Normal", "1.0" }, { "Rápida", "1.25" } };

    private File archivo;
    private String clave;
    private Motor.Previa previa;
    private int pagina, total;
    private String idiomaDoc = "es";
    private final Map<String, List<Object>> cacheTrozos = new HashMap<>();
    private List<Object> voces = new ArrayList<>();
    private final List<Object> vocesEs = new ArrayList<>(), vocesEn = new ArrayList<>();
    /** Lo que se está leyendo: [página, trozo]. */
    private List<Object> seg = new ArrayList<>();
    private int indice = -1;
    private boolean leyendo, pausado;

    private final ToggleGroup modo = new ToggleGroup();
    private final CheckBox encab = new CheckBox("Leer encabezados y pies de página");
    private final ComboBox<String> comboEs = new ComboBox<>(), comboEn = new ComboBox<>();
    private final ComboBox<String> comboIdioma = new ComboBox<>(), comboVel = new ComboBox<>();
    private final ToggleGroup unSolo = new ToggleGroup();
    private final Label lblArchivo = new Label("Ningún PDF elegido");
    private final Label lblHoja = new Label("Elija un PDF para empezar");
    private final Label estado = new Label("");
    private final Button btnPlay;
    private final VisorHoja visor = new VisorHoja();

    LeerPanel() {
        Ui.estilo(this);
        Button elegir = Ui.boton("Elegir PDF", UniconsLine.FILE_ALT, this::elegir);
        elegir.setMaxWidth(Double.MAX_VALUE);
        lblArchivo.setWrapText(true);
        VBox c1 = Controles.bloque(Controles.titulo("1. PDF"), elegir, lblArchivo);
        VBox c2 = Controles.bloque(Controles.titulo("2. Qué leer"));
        String[] ay = { "Lee solo la hoja que está viendo.", "Lee desde la hoja que está viendo hasta el final.",
                "Lee todo el PDF desde la primera hoja." };
        for (int i = 0; i < MODOS.length; i++) {
            RadioButton r = new RadioButton(MODOS[i][1]);
            r.setUserData(MODOS[i][0]);
            r.setToggleGroup(modo);
            r.setTooltip(HerramientaSimple.ayuda(ay[i]));
            c2.getChildren().add(r);
        }
        modo.getToggles().get(0).setSelected(true);
        encab.setWrapText(true);
        encab.setTooltip(HerramientaSimple.ayuda("Apagado: no lee lo de arriba y abajo de cada hoja (encabezados, pies "
                + "de página, números de página), que suelen repetirse. Encendido: lee todo."));
        c2.getChildren().add(encab);
        modo.selectedToggleProperty().addListener((o, a, b) -> cambioOpcion());
        encab.selectedProperty().addListener((o, a, b) -> cambioOpcion());

        comboIdioma.getItems().addAll("Automático", "Español", "Inglés");
        comboIdioma.setValue("Automático");
        comboIdioma.setTooltip(HerramientaSimple.ayuda("Automático: el programa decide en cada frase si es español o "
                + "inglés y usa la voz de ese idioma. Si elige uno, lee todo con esa voz."));
        for (String[] v : VELOCIDADES) {
            comboVel.getItems().add(v[0]);
        }
        comboVel.setValue("Normal");
        comboVel.setTooltip(HerramientaSimple.ayuda("Qué tan rápido lee."));
        comboEs.setTooltip(HerramientaSimple.ayuda("La voz de Windows para las partes en español."));
        comboEn.setTooltip(HerramientaSimple.ayuda("La voz de Windows para las partes en inglés."));
        for (ComboBox<String> c : List.of(comboEs, comboEn, comboIdioma, comboVel)) {
            c.setMaxWidth(Double.MAX_VALUE);
            c.valueProperty().addListener((o, a, b) -> cambioOpcion());
        }
        Button probar = Ui.boton("Probar voz", UniconsLine.VOLUME_UP, this::probar);
        probar.setMaxWidth(Double.MAX_VALUE);
        probar.setTooltip(HerramientaSimple.ayuda("Dice una frase corta con la voz y la velocidad elegidas."));
        VBox c3 = Controles.bloque(Controles.titulo("3. Voz"), Controles.conEtiqueta("Voz en español", comboEs),
                Controles.conEtiqueta("Voz en inglés", comboEn), Controles.conEtiqueta("Idioma del texto", comboIdioma),
                Controles.conEtiqueta("Velocidad", comboVel), probar);
        RadioButton uno = new RadioButton("Un solo MP3");
        uno.setUserData(true);
        uno.setToggleGroup(unSolo);
        uno.setSelected(true);
        uno.setTooltip(HerramientaSimple.ayuda("Todo lo elegido en un solo archivo de audio."));
        RadioButton varios = new RadioButton("Un MP3 por página");
        varios.setUserData(false);
        varios.setToggleGroup(unSolo);
        varios.setTooltip(HerramientaSimple.ayuda("Un archivo de audio por cada hoja (\"nombre - Página 001.mp3\"...)."));
        Button mp3 = Ui.boton("Guardar como MP3", UniconsLine.SAVE, this::guardarMp3);
        mp3.setMaxWidth(Double.MAX_VALUE);
        mp3.setTooltip(HerramientaSimple.ayuda("Guarda en MP3 lo elegido en \"2. Qué leer\", con la voz y velocidad de "
                + "arriba. Le pregunta en qué carpeta."));
        Label nota = Controles.nota("Se guarda lo elegido en 2. Qué leer, con la voz y velocidad de arriba.");
        nota.setMinHeight(Region.USE_PREF_SIZE);
        VBox c4 = Controles.bloque(Controles.titulo("4. Guardar como MP3"), uno, varios, mp3, nota);
        VBox izqC = new VBox(14, c1, c2, c3, c4);
        izqC.setPadding(new Insets(10));
        ScrollPane s = new ScrollPane(izqC);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(s, Priority.ALWAYS);
        Button manual = Ui.boton("Manual", UniconsLine.BOOK_OPEN, () -> ManualPanel.abrir(this, "extra-leer"));
        manual.setMaxWidth(Double.MAX_VALUE);
        VBox abajo = new VBox(6, manual);
        abajo.setPadding(new Insets(8));
        VBox izq = new VBox(s, abajo);
        izq.setPrefWidth(340);
        izq.setMinWidth(280);
        izq.getStyleClass().addAll(Style.CONTAINER.css());
        setLeft(izq);

        Button ant = Ui.boton("Hoja anterior", UniconsLine.ANGLE_LEFT, () -> ir(-1));
        Button sig = Ui.boton("Hoja siguiente", UniconsLine.ANGLE_RIGHT, () -> ir(1));
        lblHoja.setStyle("-fx-font-weight: bold;");
        HBox nav = new HBox(8, ant, lblHoja, sig, new Region(), estado);
        HBox.setHgrow(nav.getChildren().get(3), Priority.ALWAYS);
        nav.setAlignment(Pos.CENTER_LEFT);
        nav.setPadding(new Insets(6));
        btnPlay = Ui.boton("Reproducir", UniconsLine.PLAY, this::playPausa);
        btnPlay.getStyleClass().addAll("footer-button", "run-button");
        btnPlay.setTooltip(HerramientaSimple.ayuda("Empieza a leer (o pausa / sigue). También con la barra espaciadora."));
        Button detener = Ui.boton("Detener", UniconsLine.STOP_CIRCLE, this::detener);
        detener.setTooltip(HerramientaSimple.ayuda("Deja de leer."));
        HBox ctrl = new HBox(8, btnPlay, detener);
        ctrl.setPadding(new Insets(6));
        ctrl.setAlignment(Pos.CENTER_LEFT);
        visor.modo = "libre";
        visor.alRedibujar = this::resaltar;
        visor.alSoltarArchivos(f -> {
            File pdf = f.stream().filter(x -> x.getName().toLowerCase().endsWith(".pdf")).findFirst().orElse(null);
            if (pdf != null) {
                cargar(pdf);
            }
        });
        BorderPane der = new BorderPane(visor);
        der.setTop(nav);
        der.setBottom(ctrl);
        der.getStyleClass().addAll(Style.CONTAINER.css());
        setCenter(der);
        BorderPane.setMargin(der, new Insets(0, 0, 0, 4));
        setOnKeyPressed(e -> {
            if (e.getTarget() instanceof javafx.scene.control.TextInputControl) {
                return;
            }
            switch (e.getCode()) {
                case SPACE -> {
                    playPausa();
                    e.consume();
                }
                case LEFT -> ir(-1);
                case RIGHT -> ir(1);
                case ESCAPE -> detener();
                default -> {
                }
            }
        });
        cargarVoces();
    }

    private MotorExtra voz() throws IOException {
        return MotorExtra.compartido("voz");
    }

    private void cargarVoces() {
        if (MotorExtra.porQueNoHay() != null) {
            estado.setText("Falta el motor de las herramientas extra.");
            return;
        }
        Thread t = new Thread(() -> {
            try {
                List<Object> v = Json.comoLista(voz().llamar("ayudas.voces", Map.of(), null));
                Platform.runLater(() -> ponerVoces(v));
            } catch (IOException e) {
                Platform.runLater(() -> ponerVoces(List.of()));
            }
        }, "leer-voces");
        t.setDaemon(true);
        t.start();
    }

    private void ponerVoces(List<Object> v) {
        voces = v;
        vocesEs.clear();
        vocesEn.clear();
        for (Object o : v) {
            List<Object> x = Json.comoLista(o);
            if (x.size() >= 3) {
                ("es".equals(Json.texto(x.get(2))) ? vocesEs : vocesEn).add(x);
            }
        }
        comboEs.getItems().setAll(vocesEs.isEmpty() ? List.of("No hay voces en español") :
                vocesEs.stream().map(x -> Json.texto(Json.comoLista(x).get(1))).toList());
        comboEn.getItems().setAll(vocesEn.isEmpty() ? List.of("No hay voces en inglés") :
                vocesEn.stream().map(x -> Json.texto(Json.comoLista(x).get(1))).toList());
        comboEs.getSelectionModel().select(0);
        comboEn.getSelectionModel().select(0);
        if (v.isEmpty()) {
            estado.setText("No se encontraron voces en Windows. Revise la configuración de voz.");
        }
    }

    private Map<String, Object> preferidas() {
        Map<String, Object> m = new HashMap<>();
        int a = comboEs.getSelectionModel().getSelectedIndex(), b = comboEn.getSelectionModel().getSelectedIndex();
        if (a >= 0 && a < vocesEs.size()) {
            m.put("es", Json.comoLista(vocesEs.get(a)).get(0));
        }
        if (b >= 0 && b < vocesEn.size()) {
            m.put("en", Json.comoLista(vocesEn.get(b)).get(0));
        }
        return m;
    }

    private double velocidad() {
        for (String[] v : VELOCIDADES) {
            if (v[0].equals(comboVel.getValue())) {
                return Double.parseDouble(v[1]);
            }
        }
        return 1.0;
    }

    private String idiomaFijo() {
        return switch (String.valueOf(comboIdioma.getValue())) {
            case "Español" -> "es";
            case "Inglés" -> "en";
            default -> null;
        };
    }

    private String modo() {
        return modo.getSelectedToggle() == null ? "pagina" : String.valueOf(modo.getSelectedToggle().getUserData());
    }

    private void cambioOpcion() {
        cacheTrozos.clear();
        if (leyendo) {
            detener();
        }
    }

    // ------------------------------------------------------------ PDF
    private void elegir() {
        List<File> f = Ui.elegirPdfs(this, false);
        if (f != null && !f.isEmpty()) {
            cargar(f.get(0));
        }
    }

    void cargar(File pdf) {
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
        detener();
        String k = c;
        Ui.enSegundoPlano(this, "Abriendo", false, p -> {
            Map<String, Object> r = Json.comoMapa(voz().llamar("ayudas.voz_preparar", Json.mapa("ruta",
                    pdf.getAbsolutePath(), "clave", k), null));
            return new Object[] { r, new Motor.Previa(pdf, k) };
        }, r -> {
            Map<String, Object> d = Json.comoMapa(r[0]);
            archivo = pdf;
            clave = k;
            previa = (Motor.Previa) r[1];
            total = (int) Json.entero(d.get("total"), 0);
            idiomaDoc = Json.texto(d.get("idioma_doc"));
            pagina = 0;
            cacheTrozos.clear();
            lblArchivo.setText(pdf.getName());
            pintarHoja();
        }, e -> Ui.error(this, Ui.textoError(e)));
    }

    private void pintarHoja() {
        if (previa == null) {
            lblHoja.setText("Elija un PDF para empezar");
            return;
        }
        visor.poner(previa, pagina);
        lblHoja.setText("Hoja " + (pagina + 1) + " / " + total);
    }

    private void ir(int paso) {
        if (previa == null) {
            return;
        }
        int nueva = Math.min(Math.max(0, pagina + paso), total - 1);
        if (nueva == pagina) {
            return;
        }
        boolean estaba = leyendo;
        pagina = nueva;
        pintarHoja();
        if (estaba) {
            leer(nueva, "desde");
        }
    }

    private List<Integer> paginas(String m, int desde) {
        List<Integer> r = new ArrayList<>();
        switch (m) {
            case "pagina" -> r.add(desde);
            case "desde" -> {
                for (int i = desde; i < total; i++) {
                    r.add(i);
                }
            }
            default -> {
                for (int i = 0; i < total; i++) {
                    r.add(i);
                }
            }
        }
        return r;
    }

    /** Los trozos de esas páginas ([página, trozo]...), del motor (y guardados para no pedirlos otra vez). */
    private List<Object> trozos(List<Integer> pags) throws IOException {
        List<Object> r = new ArrayList<>();
        List<Integer> faltan = new ArrayList<>();
        String base = encab.isSelected() + "|" + idiomaFijo() + "|";
        for (int p : pags) {
            if (!cacheTrozos.containsKey(base + p)) {
                faltan.add(p);
            }
        }
        if (!faltan.isEmpty()) {
            List<Object> nuevos = Json.comoLista(voz().llamar("ayudas.voz_trozos", Json.mapa("ruta",
                    archivo.getAbsolutePath(), "paginas", faltan, "quitar_encabezados", !encab.isSelected(),
                    "idioma_doc", idiomaDoc, "idioma_fijo", idiomaFijo(), "clave", clave), null));
            for (int p : faltan) {
                cacheTrozos.put(base + p, new ArrayList<>());
            }
            for (Object o : nuevos) {
                List<Object> x = Json.comoLista(o);
                cacheTrozos.get(base + Json.entero(x.get(0), 0)).add(o);
            }
        }
        for (int p : pags) {
            r.addAll(cacheTrozos.get(base + p));
        }
        return r;
    }

    // ------------------------------------------------------------ leer
    private void playPausa() {
        if (previa == null) {
            Ui.aviso(this, "Primero elija un PDF.");
            return;
        }
        if (leyendo) {
            pausado = !pausado;
            enHilo(pausado ? "ayudas.voz_pausar" : "ayudas.voz_reanudar");
            btnPlay.setText(pausado ? "Reanudar" : "Pausar");
            estado.setText(pausado ? "En pausa" : "Leyendo");
            return;
        }
        leer(pagina, modo());
    }

    private void enHilo(String fn) {
        Thread t = new Thread(() -> {
            try {
                voz().llamar(fn, Map.of(), null);
            } catch (IOException e) {
                // nada
            }
        }, "leer-control");
        t.setDaemon(true);
        t.start();
    }

    private void leer(int desde, String m) {
        List<Integer> pags = paginas(m, desde);
        Map<String, Object> pref = preferidas();
        double vel = velocidad();
        List<Object> vcs = voces;
        estado.setText("Preparando…");
        Thread t = new Thread(() -> {
            try {
                List<Object> s = trozos(pags);
                if (s.isEmpty()) {
                    Platform.runLater(this::sinTexto);
                    return;
                }
                if (vcs.isEmpty()) {
                    Platform.runLater(() -> Ui.aviso(this, "No se encontraron voces en Windows. Revise en "
                            + "Configuración de Windows → Hora e idioma → Voz."));
                    return;
                }
                List<Object> soloTrozos = new ArrayList<>();
                for (Object o : s) {
                    soloTrozos.add(Json.comoLista(o).get(1));
                }
                Platform.runLater(() -> {
                    seg = s;
                    indice = -1;
                    leyendo = true;
                    pausado = false;
                    btnPlay.setText("Pausar");
                    estado.setText("Leyendo");
                });
                voz().llamar("ayudas.voz_leer", Json.mapa("trozos", soloTrozos, "voces_lista", vcs, "preferida", pref,
                        "velocidad", vel, "desde", 0), null, aviso -> {
                            int i = (int) Json.entero(aviso.get("avance"), -1);
                            Platform.runLater(() -> mostrarTrozo(s, i));
                        });
                Platform.runLater(() -> {
                    if (seg == s) {
                        terminado("Listo");
                    }
                });
            } catch (IOException e) {
                Platform.runLater(() -> {
                    terminado("");
                    Ui.error(this, Ui.textoError(e));
                });
            }
        }, "leer-en-voz");
        t.setDaemon(true);
        t.start();
    }

    private void sinTexto() {
        estado.setText("");
        if (Ui.pregunta(this, "Este PDF no tiene texto (es una foto de papel). Para leerlo en voz alta primero hay "
                + "que hacerle OCR (reconocer las letras).\n\n¿Quiere ir a la herramienta \"OCR (leer escaneados)\"?",
                "Sin texto")) {
            eventStudio().broadcast(new SetActiveContentItemRequest(ExtrasTools.Ocr.ID));
        }
    }

    private void mostrarTrozo(List<Object> s, int i) {
        if (s != seg || i < 0 || i >= s.size()) {
            return;
        }
        indice = i;
        int pag = (int) Json.entero(Json.comoLista(s.get(i)).get(0), 0);
        if (pag != pagina) {
            pagina = pag;
            pintarHoja();
        } else {
            resaltar();
        }
    }

    private void resaltar() {
        visor.capa.getChildren().clear();
        if (!leyendo || indice < 0 || indice >= seg.size()) {
            return;
        }
        List<Object> x = Json.comoLista(seg.get(indice));
        if (Json.entero(x.get(0), -1) != pagina) {
            return;
        }
        List<Object> r = Json.comoLista(Json.comoMapa(x.get(1)).get("rect"));
        if (r.size() < 4) {
            return;
        }
        double[] q = visor.rectPantalla(new double[] { Json.numero(r.get(0), 0), Json.numero(r.get(1), 0),
                Json.numero(r.get(2), 0), Json.numero(r.get(3), 0) });
        Rectangle m = new Rectangle(q[0] - 3, q[1] - 3, q[2] + 6, q[3] + 6);
        m.setFill(Color.web("#fde68a", 0.5));
        m.setStroke(Color.web("#f59e0b"));
        m.setStrokeWidth(2);
        m.setMouseTransparent(true);
        visor.capa.getChildren().add(m);
    }

    private void terminado(String texto) {
        leyendo = false;
        pausado = false;
        seg = new ArrayList<>();
        indice = -1;
        btnPlay.setText("Reproducir");
        estado.setText(texto);
        resaltar();
    }

    private void detener() {
        if (leyendo) {
            enHilo("ayudas.voz_detener");
        }
        terminado("");
    }

    private void probar() {
        Map<String, Object> p = preferidas();
        Object v = "Inglés".equals(comboIdioma.getValue()) ? p.get("en") : p.getOrDefault("es", p.get("en"));
        String frase = "Inglés".equals(comboIdioma.getValue()) ? "Hello, this is a voice test." :
                "Hola, esta es una prueba de la voz.";
        double vel = velocidad();
        Thread t = new Thread(() -> {
            try {
                voz().llamar("ayudas.voz_probar", Json.mapa("texto", frase, "voz_id", v, "velocidad", vel), null);
            } catch (IOException e) {
                Platform.runLater(() -> Ui.error(this, Ui.textoError(e)));
            }
        }, "leer-probar");
        t.setDaemon(true);
        t.start();
    }

    private void guardarMp3() {
        if (previa == null) {
            Ui.aviso(this, "Primero elija un PDF.");
            return;
        }
        File carpeta = Ui.elegirCarpeta(this, "Carpeta para los MP3", archivo.getAbsoluteFile().getParentFile());
        if (carpeta == null) {
            return;
        }
        List<Integer> pags = paginas(modo(), pagina);
        Map<String, Object> pref = preferidas();
        double vel = velocidad();
        boolean uno = Boolean.TRUE.equals(unSolo.getSelectedToggle().getUserData());
        String base = Motor.sinExtension(archivo.getName());
        List<Object> vcs = voces;
        Ui.enSegundoPlano(this, "Guardando audio MP3", true, p -> {
            List<Object> s = trozos(pags);
            if (s.isEmpty()) {
                throw new IOException("Lo elegido no tiene texto para leer (puede ser un escaneo: use primero OCR).");
            }
            Map<Long, List<Object>> porPagina = new java.util.TreeMap<>();
            for (Object o : s) {
                List<Object> x = Json.comoLista(o);
                porPagina.computeIfAbsent(Json.entero(x.get(0), 0), k -> new ArrayList<>()).add(x.get(1));
            }
            List<Object> grupos = new ArrayList<>();
            porPagina.forEach((k, v) -> grupos.add(List.of(k, v)));
            try (MotorExtra m = MotorExtra.abrir()) {
                Object r = m.llamar("ayudas.voz_mp3", Json.mapa("grupos", grupos, "carpeta", carpeta.getAbsolutePath(),
                        "nombre_base", base, "voces_lista", vcs, "velocidad", vel, "preferida", pref, "un_solo", uno), p);
                m.terminar();
                return Json.comoLista(r);
            }
        }, r -> Ui.terminado(this, carpeta, "Audio guardado", "Se guardaron " + r.size() + (r.size() == 1 ?
                " archivo de audio." : " archivos de audio.")), e -> {
                    if (!(e instanceof Dividir.Cancelado)) {
                        Ui.error(this, Ui.textoError(e));
                    }
                });
    }

    // ------------------------------------------------------------ para las pruebas
    int totalParaPrueba() {
        return total;
    }

    StackPane visorParaPrueba() {
        return visor;
    }
}
