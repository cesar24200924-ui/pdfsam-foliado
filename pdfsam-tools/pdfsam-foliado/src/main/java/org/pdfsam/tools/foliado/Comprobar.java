/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * Revisión del programa ya armado (portable o instalado): abre un comprimido con el motor de 7-Zip y dice cuántos
 * archivos trae. Se usa al armar el programa, para comprobar que los RAR, 7z... se abren igual que en la computadora
 * del usuario. Uso: java -m org.pdfsam.tools.foliado/org.pdfsam.tools.foliado.Comprobar archivo [contraseña]
 */
public final class Comprobar {
    private Comprobar() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--motor".equals(args[0])) {
            motor();
            return;
        }
        File archivo = new File(args[0]);
        String clave = args.length > 1 ? args[1] : null;
        Path destino = Files.createTempDirectory("comprobar_");
        Comprimidos.extraer(archivo.toPath(), destino, (n, mala) -> mala ? null : clave);
        long archivos;
        try (Stream<Path> s = Files.walk(destino)) {
            archivos = s.filter(Files::isRegularFile).count();
        }
        System.out.println("OK: " + archivo.getName() + " -> " + archivos + " archivos");
        Lote.borrar(destino);
        if (archivos == 0) {
            System.exit(2);
        }
    }

    /**
     * Revisa el motor de las herramientas extra desde el programa ya armado (igual que lo usa una pantalla): que se
     * encuentre la carpeta "motor", que responda, y que el OCR lea de verdad una hoja escaneada (una imagen con
     * letras, sin texto).
     */
    private static void motor() throws Exception {
        System.out.println("Carpeta del motor: " + MotorExtra.carpetaMotor());
        String falta = MotorExtra.porQueNoHay();
        if (falta != null) {
            System.out.println("FALTA EL MOTOR: " + falta);
            System.exit(3);
        }
        Path dir = Files.createTempDirectory("comprobar_motor_");
        File pdf = dir.resolve("escaneado.pdf").toFile();
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(1700, 2200,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, 1700, 2200);
        g.setColor(java.awt.Color.BLACK);
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new java.awt.Font(java.awt.Font.SERIF, java.awt.Font.PLAIN, 64));
        g.drawString("FACTURA NUMERO 12345", 150, 400);
        g.drawString("Servicio de Administracion de Rentas", 150, 520);
        g.dispose();
        try (org.sejda.sambox.pdmodel.PDDocument d = new org.sejda.sambox.pdmodel.PDDocument()) {
            org.sejda.sambox.pdmodel.PDPage hoja = new org.sejda.sambox.pdmodel.PDPage(
                    org.sejda.sambox.pdmodel.common.PDRectangle.LETTER);
            d.addPage(hoja);
            var x = org.sejda.sambox.pdmodel.graphics.image.LosslessFactory.createFromImage(img);
            try (var cs = new org.sejda.sambox.pdmodel.PDPageContentStream(d, hoja)) {
                cs.drawImage(x, 0, 0, 612, 792);
            }
            d.writeTo(pdf);
        }
        File txt = dir.resolve("escaneado.txt").toFile();
        try (MotorExtra m = MotorExtra.abrir()) {
            System.out.println("Motor: " + m.llamar("ayudas.hola", Json.mapa(), null));
            m.llamar("ayudas.ocr_o_texto", Json.mapa("ruta", pdf.getAbsolutePath(), "salida", txt.getAbsolutePath(),
                    "modo", "txt", "idiomas", "spa+eng", "clave", null), null);
            m.terminar();
        }
        String leido = Files.readString(txt.toPath());
        System.out.println("El OCR leyó: " + leido.trim().replaceAll("\\s+", " "));
        if (!leido.toUpperCase().contains("FACTURA")) {
            System.out.println("EL OCR NO LEYO LA HOJA");
            System.exit(4);
        }
        System.out.println("OK: motor y OCR funcionando");
        Lote.borrar(dir);
    }
}
