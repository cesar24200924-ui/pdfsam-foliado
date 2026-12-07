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
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.unicons.UniconsLine;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Las herramientas "de un paso" del motor extra, una por clase: Comprimir, Proteger, Quitar contraseña, Quitar
 * links, OCR, Reparar, PDF a Word, PDF a Excel, PDF a imagen, Word / Excel a PDF y Limpiar datos ocultos. Todas usan
 * la pantalla común {@link HerramientaSimple}.
 */
final class ExtrasSimples {
    private ExtrasSimples() {
    }

    static String ruta(File f) {
        return f.getAbsolutePath();
    }

    // ================================================================ Comprimir
    static final class Comprimir extends HerramientaSimple {
        private final ToggleGroup nivel;
        private final TextField objetivo;

        Comprimir() {
            super(new HerramientaSimple.Datos("Comprimir PDF",
                    "Baja el peso del PDF reduciendo las imágenes. El texto no pierde calidad.", "comprimido", ".pdf",
                    "Comprimir", UniconsLine.COMPRESS_ALT, "extra-comprimir"));
            vigilar = false;
            titulo("¿Cuánto comprimir?");
            nivel = radios("baja", "Compresión baja", "Casi no se nota la diferencia",
                    "Achica solo las imágenes muy grandes y las guarda con buena calidad. Baja algo el peso; las "
                            + "imágenes se ven casi igual.",
                    "media", "Compresión media (recomendada)", "Buen equilibrio entre peso y calidad",
                    "Lo normal: las imágenes se siguen leyendo bien y el peso baja bastante.",
                    "alta", "Compresión alta", "El archivo más liviano; las fotos pierden calidad",
                    "El peso baja lo más posible, pero las fotos y escaneos se ven más borrosos.",
                    "hasta", "Que quede en un peso (MB)", "Prueba de menos a más hasta que pese lo que usted diga",
                    "Escriba abajo cuántos MB puede pesar como máximo (por ejemplo 5). El programa prueba primero "
                            + "la compresión baja; si todavía pesa más, la media; y si hace falta, la alta. Se queda "
                            + "con la primera que entre. Si ni con la alta entra, le dice cuánto quedó.");
            elegirValor(nivel, "media");
            objetivo = campo("Peso máximo (solo para \"Que quede en un peso\")",
                    "Cuántos MB puede pesar el PDF comprimido. Ej.: 5 o 9,5.", false);
            objetivo.setText("5");
            objetivo.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                    () -> !"hasta".equals(valor(nivel, "")), nivel.selectedToggleProperty()));
        }

        @Override
        protected String validar() {
            if ("hasta".equals(valor(nivel, "")) && Dividir.limite(objetivo.getText()) == null) {
                return "Escriba cuántos MB puede pesar, por ejemplo 5.";
            }
            return null;
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            String n = valor(nivel, "media");
            if ("hasta".equals(n)) {
                return m.llamar("ayudas.comprimir_hasta", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                        "objetivo", Dividir.limite(objetivo.getText()), "clave", clave), p);
            }
            return m.llamar("ayudas.comprimir_y_medir", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "nivel", n, "clave", clave), p);
        }

        @Override
        protected String detalleFinal(List<Object> resultados) {
            if (resultados.size() == 1) {
                List<Object> r = Json.comoLista(resultados.get(0));
                if (r.size() >= 3) {
                    long a = Json.entero(r.get(1), 0), d = Json.entero(r.get(2), 0);
                    long ahorro = Math.max(0, 100 - d * 100 / Math.max(1, a));
                    String s = "Antes: " + Dividir.textoPeso(a) + "  ·  Ahora: " + Dividir.textoPeso(d) + "  ·  "
                            + ahorro + " % menos";
                    if (r.size() >= 5) {
                        s += "\nNivel usado: " + r.get(3) + (Json.si(r.get(4)) ? "" :
                                "\n⚠ Ni con la compresión alta llegó al peso pedido: este es el más liviano posible.");
                    }
                    return s;
                }
            }
            return "";
        }
    }

    // ================================================================ Proteger
    static final class Proteger extends HerramientaSimple {
        private final TextField c1, c2, c3;
        private final CheckBox imp, cop, mod;

        Proteger() {
            super(new HerramientaSimple.Datos("Proteger PDF",
                    "Pone contraseña al PDF y decide qué se permite hacer con él.", "protegido", ".pdf", "Proteger",
                    UniconsLine.LOCK, "extra-proteger"));
            vigilar = false;
            c1 = campo("Contraseña para abrir (vacía = se abre sin contraseña)",
                    "Quien abra el PDF tendrá que escribir esta contraseña. Si la deja vacía, el PDF se abre sin "
                            + "contraseña pero igual lleva las restricciones de abajo.", true);
            c2 = campo("Repetir contraseña", "Escríbala otra vez, para estar seguros de que no hay un error.", true);
            c3 = campo("Contraseña del dueño (para quitar las restricciones)",
                    "Con esta contraseña se pueden quitar las restricciones (imprimir, copiar...). Guárdela bien.",
                    true);
            titulo("Permitir:");
            imp = casilla("Imprimir", true, null, "Si se desmarca, el PDF no se podrá imprimir.");
            cop = casilla("Copiar texto", false, null, "Si se desmarca, no se podrá copiar el texto del PDF.");
            mod = casilla("Modificar (editar, llenar, anotar)", false, null,
                    "Si se desmarca, no se podrá editar, llenar formularios ni poner notas.");
        }

        @Override
        protected String validar() {
            if (!c1.getText().equals(c2.getText())) {
                return "Las dos contraseñas no son iguales.";
            }
            if (c1.getText().isEmpty() && c3.getText().isEmpty()) {
                return "Escriba al menos una contraseña.";
            }
            return null;
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("motor_pdf.proteger", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "clave_abrir", c1.getText(), "clave_duenio", c3.getText(), "imprimir", imp.isSelected(),
                    "copiar", cop.isSelected(), "modificar", mod.isSelected(), "clave", clave), p);
        }
    }

    // ================================================================ Quitar contraseña
    static final class Desproteger extends HerramientaSimple {
        private final TextField clave;

        Desproteger() {
            super(new HerramientaSimple.Datos("Quitar contraseña",
                    "Quita la contraseña y las restricciones (imprimir, copiar...). Las restricciones se quitan sin "
                            + "saber la contraseña; si el PDF pide contraseña para ABRIRSE, hay que escribirla.",
                    "sin_clave", ".pdf", "Quitar contraseña", UniconsLine.UNLOCK, "extra-desproteger"));
            clave = campo("Contraseña para abrir (si la tiene; para carpetas se usa en todos)",
                    "Solo hace falta si el PDF pide contraseña para abrirse. Si solo tiene restricciones (no deja "
                            + "imprimir o copiar), déjela vacía: se quitan igual.", true);
        }

        @Override
        protected boolean pedirClaveAlElegir() {
            return false;
        }

        @Override
        protected void extraPrevia(File pdf, String c) {
            Thread t = new Thread(() -> {
                try {
                    Map<String, Object> d = Json.comoMapa(MotorExtra.consultar("motor_pdf.info",
                            Json.mapa("ruta", ruta(pdf))));
                    String txt = pdf.getName() + ":  " + (Json.si(d.get("protegido")) ? "pide contraseña para abrirse" :
                            Json.si(d.get("restringido")) ? "tiene restricciones" : "no tiene contraseña");
                    Label l = Controles.titulo(txt);
                    ponerExtra(l);
                    if (Json.si(d.get("protegido")) && clave.getText().isEmpty()) {
                        Platform.runLater(() -> {
                            String k = Ui.pedirClave(this, pdf.getName(), null);
                            if (k != null) {
                                clave.setText(k);
                            }
                        });
                    }
                } catch (IOException e) {
                    // sin vista previa
                }
            }, "extra-previa");
            t.setDaemon(true);
            t.start();
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String c, Ui.Progreso p)
                throws IOException {
            String k = clave.getText().isEmpty() ? c : clave.getText();
            return m.llamar("motor_pdf.desproteger", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "clave", k), p);
        }
    }

    // ================================================================ Quitar links
    static final class QuitarLinks extends HerramientaSimple {
        private final CheckBox web, internos, archivosLinks;

        QuitarLinks() {
            super(new HerramientaSimple.Datos("Quitar links",
                    "Quita los links que abren páginas de internet al dar clic en la hoja. El contenido de la hoja "
                            + "no cambia.", "sin_links", ".pdf", "Quitar links", UniconsLine.LINK_BROKEN,
                    "extra-links"));
            web = casilla("Links a páginas web (internet)", true, "Los que abren el navegador al dar clic en la hoja",
                    "Quita los links que abren una página de internet o un correo al dar clic.");
            internos = casilla("Links internos", false, "Los que saltan a otra hoja del mismo PDF (ej. un índice)",
                    "Quita los links que llevan a otra hoja del mismo PDF (por ejemplo los de un índice).");
            archivosLinks = casilla("Links a archivos o programas", false, "Los que intentan abrir otro archivo",
                    "Quita los links que intentan abrir otro archivo o programa de la computadora.");
        }

        private List<String> tipos() {
            List<String> t = new ArrayList<>();
            if (web.isSelected()) {
                t.add("web");
            }
            if (internos.isSelected()) {
                t.add("interno");
            }
            if (archivosLinks.isSelected()) {
                t.add("archivo");
            }
            return t;
        }

        @Override
        protected String validar() {
            return tipos().isEmpty() ? "Marque al menos un tipo de link." : null;
        }

        @Override
        protected void extraPrevia(File pdf, String clave) {
            Thread t = new Thread(() -> {
                try {
                    List<Object> links = Json.comoLista(MotorExtra.consultar("motor_pdf.listar_links",
                            Json.mapa("ruta", ruta(pdf), "clave", clave)));
                    long webs = links.stream().filter(l -> "web".equals(Json.texto(Json.comoLista(l).get(1)))).count();
                    Label l = Controles.titulo("Links encontrados: " + links.size() + " (" + webs + " a páginas web)");
                    l.getStyleClass().add("foliado-acento");
                    ListView<String> lv = new ListView<>();
                    lv.setPrefHeight(130);
                    for (Object o : links.subList(0, Math.min(200, links.size()))) {
                        List<Object> x = Json.comoLista(o);
                        String tipo = Json.texto(x.get(1));
                        lv.getItems().add("Hoja " + x.get(0) + "  ·  " + ("web".equals(tipo) ? "página web" :
                                "interno".equals(tipo) ? "interno" : "archivo") + "  ·  " + Json.texto(x.get(2)));
                    }
                    if (links.isEmpty()) {
                        ponerExtra(l);
                    } else {
                        ponerExtra(l, lv);
                    }
                } catch (IOException e) {
                    // sin vista previa
                }
            }, "extra-previa");
            t.setDaemon(true);
            t.start();
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("motor_pdf.quitar_links", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "tipos", tipos(), "clave", clave), p);
        }

        @Override
        protected String detalleFinal(List<Object> resultados) {
            long total = 0;
            for (Object r : resultados) {
                List<Object> l = Json.comoLista(r);
                if (l.size() == 2) {
                    total += Json.entero(l.get(1), 0);
                }
            }
            return "Links quitados: " + total;
        }
    }

    // ================================================================ OCR
    static final class Ocr extends HerramientaSimple {
        private final ToggleGroup modo, idioma;

        Ocr() {
            super(new HerramientaSimple.Datos("OCR (leer escaneados)",
                    "Lee el texto de los PDF escaneados para que se pueda buscar (Ctrl+F) y copiar. Las hojas que ya "
                            + "tienen texto no se tocan.", "buscable", ".pdf", "Leer texto", UniconsLine.SEARCH_ALT,
                    "extra-ocr"));
            Label que = Controles.nota("¿Qué es el OCR? Un escaneo es como una FOTO de la hoja: se ven las letras, "
                    + "pero la computadora no sabe qué dicen, por eso no se pueden buscar ni copiar. El OCR "
                    + "(reconocimiento de letras) mira esa foto, reconoce cada letra y le pone el texto escondido "
                    + "debajo. La hoja se ve igualita, pero ya se puede buscar con Ctrl+F y copiar.");
            que.setMinHeight(Region.USE_PREF_SIZE);
            que.setStyle("-fx-font-size: 0.92em; -fx-background-color: rgba(76,175,80,0.12); -fx-padding: 6;"
                    + " -fx-background-radius: 6;");
            opciones.getChildren().add(que);
            modo = radios("pdf", "Hacer el PDF buscable", "Queda igual, pero con el texto seleccionable",
                    "Guarda un PDF igual al original, pero con el texto reconocido escondido debajo de cada hoja "
                            + "escaneada: se puede buscar (Ctrl+F) y copiar.",
                    "txt", "Extraer el texto a un archivo .txt", "Todo el texto, hoja por hoja",
                    "Guarda solo el texto (sin imágenes) en un archivo de texto, hoja por hoja. Útil para copiarlo "
                            + "a Word o a un correo.");
            titulo("Idioma del documento");
            idioma = radios("spa+eng", "Español e inglés", null, "Para documentos en español que traen palabras "
                            + "en inglés (lo más común).",
                    "spa", "Solo español", null, "Un poco más exacto si todo está en español.",
                    "eng", "Solo inglés", null, "Para documentos en inglés.");
            new Thread(() -> {
                try {
                    Map<String, Object> h = Json.comoMapa(MotorExtra.consultar("ayudas.hola", Map.of()));
                    if (!Json.si(h.get("ocr"))) {
                        Label aviso = Controles.nota("Aviso: no se encontró el lector de texto (OCR) en este programa.");
                        aviso.setStyle("-fx-text-fill: #d32f2f;");
                        Platform.runLater(() -> opciones.getChildren().add(aviso));
                    }
                } catch (IOException e) {
                    // se avisa al usarlo
                }
            }, "extra-ocr-revisar") {
                {
                    setDaemon(true);
                }
            }.start();
        }

        @Override
        protected String sufijo() {
            return "txt".equals(valor(modo, "pdf")) ? "texto" : "buscable";
        }

        @Override
        protected String extSalida() {
            return "txt".equals(valor(modo, "pdf")) ? ".txt" : ".pdf";
        }

        @Override
        void ejecutar() {
            if (!Config.si("ocr.explicado", false)) {
                javafx.scene.control.Alert a = new javafx.scene.control.Alert(
                        javafx.scene.control.Alert.AlertType.INFORMATION);
                a.initOwner(Ui.ventana(this));
                a.setTitle("¿Qué es el OCR?");
                a.setHeaderText("¿Qué es el OCR?");
                CheckBox no = new CheckBox("No volver a mostrar");
                Label l = new Label("Un PDF escaneado es como una foto de cada hoja: usted ve las letras, pero la "
                        + "computadora no sabe qué dicen. Por eso no se puede buscar una palabra con Ctrl+F ni copiar "
                        + "el texto.\n\nEl OCR (\"reconocimiento de letras\") mira cada hoja como lo haría una "
                        + "persona, reconoce las letras y le pone el texto escondido debajo. La hoja se ve igualita, "
                        + "pero ya se puede buscar y copiar.\n\nTarda un poco por hoja (más en PDF largos). Las hojas "
                        + "que ya tienen texto no se tocan.");
                l.setWrapText(true);
                l.setMaxWidth(460);
                VBox v = new VBox(10, l, no);
                v.setPadding(new Insets(10));
                a.getDialogPane().setContent(v);
                Ui.estiloDialogo(a.getDialogPane());
                if (a.showAndWait().filter(b -> b == ButtonType.OK).isEmpty()) {
                    return;
                }
                if (no.isSelected()) {
                    Config.poner("ocr.explicado", true);
                    Config.guardar();
                }
            }
            super.ejecutar();
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("ayudas.ocr_o_texto", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "modo", valor(modo, "pdf"), "idiomas", valor(idioma, "spa+eng"), "clave", clave), p);
        }

        @Override
        protected String detalleFinal(List<Object> resultados) {
            long hechas = 0;
            boolean alguna = false;
            for (Object r : resultados) {
                List<Object> l = Json.comoLista(r);
                if (l.size() == 2) {
                    hechas += Json.entero(l.get(1), 0);
                    alguna = true;
                }
            }
            return alguna ? "Hojas leídas con OCR: " + hechas + (hechas == 0 ?
                    "\n(Todas las hojas ya tenían texto: no hizo falta.)" : "") : "";
        }
    }

    // ================================================================ Reparar
    static final class Reparar extends HerramientaSimple {
        Reparar() {
            super(new HerramientaSimple.Datos("Reparar PDF",
                    "Intenta abrir y rescatar un PDF que no abre, sale con error o se ve incompleto.", "reparado",
                    ".pdf", "Reparar", UniconsLine.WRENCH, "extra-reparar"));
            opciones.getChildren().add(Controles.nota("No hay opciones: elija el PDF y toque \"Reparar\"."));
        }

        @Override
        protected boolean pedirClaveAlElegir() {
            return false;
        }

        @Override
        protected void extraPrevia(File pdf, String clave) {
            Thread t = new Thread(() -> {
                try {
                    Map<String, Object> d = Json.comoMapa(MotorExtra.consultar("motor_pdf.info",
                            Json.mapa("ruta", ruta(pdf))));
                    String estado = Json.si(d.get("danado")) ? "dañado" : Json.si(d.get("protegido")) ?
                            "pide contraseña" : "se abre bien (" + Json.entero(d.get("hojas"), 0) + " hojas)";
                    ponerExtra(Controles.titulo("📄 " + pdf.getName() + ":  " + estado));
                } catch (IOException e) {
                    ponerExtra(Controles.titulo("📄 " + pdf.getName() + ":  dañado"));
                }
            }, "extra-previa");
            t.setDaemon(true);
            t.start();
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("motor_pdf.reparar", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "clave", clave), p);
        }
    }

    // ================================================================ PDF a Word
    static final class PdfAWord extends HerramientaSimple {
        private final ToggleGroup modo;
        private final TextField paginas;

        PdfAWord() {
            super(new HerramientaSimple.Datos("PDF a Word",
                    "Convierte el PDF en un documento de Word que se puede editar.", "word", ".docx",
                    "Convertir a Word", UniconsLine.FILE_ALT, "extra-word"));
            vigilar = false;
            modo = radios("rapido", "Rápido (recomendado)",
                    "Lo hace el programa en segundos: textos, tablas, imágenes y gráficos.",
                    "El programa arma el Word él solo, sin abrir Word: es rápido y saca textos, tablas, imágenes y "
                            + "gráficos.",
                    "exacto", "Exacto, con Word",
                    "Usa el Word de esta computadora. Respeta mejor el diseño, pero tarda más (Word lee hoja por "
                            + "hoja).",
                    "Le pide al Word de su computadora que abra el PDF y lo guarde como documento. Queda más "
                            + "parecido al original, pero tarda más y necesita Word instalado.");
            paginas = campo("Hojas a convertir (vacío = todas; ej. 1-3, 5)",
                    "Si solo necesita algunas hojas, escríbalas: 1-3 son de la 1 a la 3; 5 es solo la 5. Vacío "
                            + "convierte todas.", false);
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("ayudas.pdf_a_word_hojas", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "clave", clave, "modo", valor(modo, "rapido"), "paginas_texto", paginas.getText()), p);
        }
    }

    // ================================================================ PDF a Excel
    static final class PdfAExcel extends HerramientaSimple {
        PdfAExcel() {
            super(new HerramientaSimple.Datos("PDF a Excel",
                    "Pasa las tablas de cada hoja a Excel (una pestaña por hoja). Los montos quedan como números.",
                    "excel", ".xlsx", "Convertir a Excel", UniconsLine.FILE_ALT, "extra-excel"));
            opciones.getChildren().add(Controles.nota("No hay opciones: cada hoja del PDF sale en una pestaña del "
                    + "Excel, con sus tablas; los montos quedan como números para poder sumarlos."));
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("motor_pdf.pdf_a_excel", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "clave", clave), p);
        }
    }

    // ================================================================ PDF a imagen
    static final class PdfAImagen extends HerramientaSimple {
        private final ToggleGroup formato, dpi;
        private final TextField paginas;

        PdfAImagen() {
            super(new HerramientaSimple.Datos("PDF a imagen", "Guarda cada hoja como imagen.", "imagenes", ".zip",
                    "Convertir a imágenes", UniconsLine.IMAGE, "extra-imagen"));
            vigilar = false;
            titulo("Formato");
            formato = radios("jpg", "JPG (más liviano)", null, "Imágenes más livianas, buenas para mandar por correo.",
                    "png", "PNG (más nítido)", null, "Imágenes más nítidas (sin borrosidad en las letras), pero pesan "
                            + "más.");
            titulo("Calidad");
            dpi = radios("100", "Normal (100 ppp)", null, "Para ver en pantalla.",
                    "150", "Buena (150 ppp)", null, "Se lee bien y no pesa tanto (recomendada).",
                    "300", "Alta, para imprimir (300 ppp)", null, "La mejor calidad, para imprimir. Pesa bastante más.");
            elegirValor(dpi, "150");
            paginas = campo("Hojas (vacío = todas; ej. 1-3, 5)",
                    "Si solo quiere algunas hojas, escríbalas: 1-3 son de la 1 a la 3; 5 es solo la 5.", false);
            opciones.getChildren().add(Controles.nota("Todas las imágenes salen juntas en un ZIP."));
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("ayudas.pdf_a_imagenes_zip", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida),
                    "formato", valor(formato, "jpg"), "dpi", Integer.parseInt(valor(dpi, "150")), "paginas_texto",
                    paginas.getText(), "clave", clave), p);
        }

        @Override
        protected String detalleFinal(List<Object> resultados) {
            long n = 0;
            for (Object r : resultados) {
                List<Object> l = Json.comoLista(r);
                if (l.size() == 2) {
                    n += Json.entero(l.get(1), 0);
                }
            }
            return n > 0 ? n + (n == 1 ? " imagen dentro del ZIP." : " imágenes dentro del ZIP.") : "";
        }
    }

    // ================================================================ Word / Excel a PDF
    static final List<String> EXT_OFFICE = List.of(".docx", ".doc", ".rtf", ".odt", ".xlsx", ".xls", ".xlsm", ".ods",
            ".csv", ".pptx", ".ppt");

    static final class OfficeAPdf extends HerramientaSimple {
        OfficeAPdf() {
            super(new HerramientaSimple.Datos("Word / Excel a PDF",
                    "Convierte documentos de Word, Excel y PowerPoint a PDF usando el Office de esta computadora "
                            + "(queda igual que el original).", "pdf", ".pdf", "Convertir a PDF",
                    UniconsLine.FILE_EXPORT, "extra-office"));
            extensiones = EXT_OFFICE;
            textoElegir("Elegir archivos");
            vigilar = false;
            opciones.getChildren().add(Controles.nota("No hay opciones: se usa el Word, Excel o PowerPoint de esta "
                    + "computadora para guardar cada archivo como PDF. Necesita Microsoft Office instalado."));
        }

        @Override
        protected File nombreSalida(File entrada, File carpeta) {
            File c = carpeta != null ? carpeta : entrada.getAbsoluteFile().getParentFile();
            return new File(c, Motor.sinExtension(entrada.getName()) + ".pdf");
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("motor_pdf.office_a_pdf", Json.mapa("ruta", ruta(entrada), "salida", ruta(salida)), p);
        }
    }

    // ================================================================ Limpiar datos ocultos
    static final class LimpiarDatos extends HerramientaSimple {
        LimpiarDatos() {
            super(new HerramientaSimple.Datos("Limpiar datos ocultos",
                    "Borra autor, programa, fechas, adjuntos ocultos y código del PDF antes de enviarlo. Lo que se ve "
                            + "en las hojas no cambia.", "limpio", ".pdf", "Limpiar", UniconsLine.BRUSH_ALT,
                    "extra-limpiar"));
            opciones.getChildren().add(Controles.nota("No hay opciones: se borra todo lo oculto (autor, programa, "
                    + "fechas, archivos adjuntos escondidos y código). Las hojas se ven igual."));
        }

        @Override
        protected Object trabajar(MotorExtra m, File entrada, File salida, String clave, Ui.Progreso p)
                throws IOException {
            return m.llamar("motor_pdf.limpiar_datos_ocultos", Json.mapa("ruta", ruta(entrada), "salida",
                    ruta(salida), "clave", clave), p);
        }
    }

    /** Una fila con etiqueta y control, para pantallas propias. */
    static HBox fila(javafx.scene.Node... n) {
        HBox h = new HBox(8, n);
        h.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        return h;
    }
}
