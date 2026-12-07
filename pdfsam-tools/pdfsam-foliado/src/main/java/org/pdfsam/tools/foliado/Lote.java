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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Procesar muchos archivos de una vez: una carpeta con todas sus subcarpetas, o un comprimido (ZIP, RAR, 7z, TAR,
 * GZ... ver Comprimidos) que también puede traer otros comprimidos adentro. Así trabaja:
 * <ol>
 * <li>preparar(): arma la lista de archivos. Si es comprimido, lo extrae AL LADO del archivo original (como
 * "Extraer aquí"; si ya existe esa carpeta, "Nombre (2)") y queda ahí como una carpeta normal, no se borra al
 * terminar (los de adentro van a una carpeta temporal interna, esos sí se cierran de vuelta a ZIP; si tienen
 * contraseña, la pregunta).</li>
 * <li>ejecutar(): procesa cada PDF y lo guarda en el destino con LA MISMA estructura de carpetas. Lo que no es PDF
 * se copia igual. Si un archivo falla, se copia el original y se anota. No se detiene.</li>
 * <li>reintentar(): al final, para los protegidos, con la contraseña que dé el usuario.</li>
 * <li>finalizar(): si el resultado es ZIP, lo arma (los comprimidos de adentro vuelven como ZIP: RAR no se puede
 * crear con programas libres).</li>
 * </ol>
 */
final class Lote {
    static final String MARCA_ZIP = ".__zip__";

    /** Lo que hace la herramienta con UN archivo. */
    @FunctionalInterface
    interface Operacion {
        void aplicar(File entrada, File salida, String clave) throws IOException;
    }

    static final class Fallido {
        final String relativo;
        final String motivo; // "protegido", "danado" u "otro"
        String mensaje;
        boolean resuelto;

        Fallido(String relativo, String motivo, String mensaje) {
            this.relativo = relativo;
            this.motivo = motivo;
            this.mensaje = mensaje;
        }

        String visible() {
            return nombreVisible(relativo);
        }
    }

    final File origen;
    final boolean esZip;
    final Path temp;
    Path raiz;
    final List<String> carpetas = new ArrayList<>();
    final List<String> archivos = new ArrayList<>();
    final List<String> procesables = new ArrayList<>();
    final List<Fallido> fallidos = new ArrayList<>();
    int hechos;
    Path destinoTrabajo;
    /** Pregunta la contraseña de los comprimidos que la tengan (null = se saltan). */
    Comprimidos.PideClave pide;
    final AtomicBoolean cancelar = new AtomicBoolean(false);
    /** Qué archivos se procesan (de fábrica solo PDF; "Word / Excel a PDF" usa los de Office). */
    List<String> extensiones = List.of(".pdf");

    Lote(File origen) throws IOException {
        this.origen = origen.getAbsoluteFile();
        this.esZip = this.origen.isFile() && Comprimidos.es(this.origen.getName());
        this.temp = Files.createTempDirectory("pdfsam_lote_");
    }

    // ------------------------------------------------------------ preparar
    /** Carpeta donde se extrajo el comprimido, si el origen era un comprimido. Se crea AL LADO del archivo
     * original (no en una carpeta temporal), con el mismo nombre, y "(2)", "(3)"... si ya existe esa carpeta.
     * Es solo de trabajo: se borra ella sola cuando {@link #limpiar()} se ejecuta (al terminar bien, al
     * cancelar, o al descartar la lista), para que nunca quede una copia descomprimida suelta junto al
     * comprimido original. */
    Path carpetaExtraida;

    Lote preparar() throws IOException {
        if (esZip) {
            Path lado = origen.toPath().getParent().resolve(Comprimidos.base(origen.getName()));
            raiz = nombreLibre(lado);
            Files.createDirectories(raiz);
            carpetaExtraida = raiz;
            abrir(origen.toPath(), raiz);
            // (los comprimidos de ADENTRO se dejan todavía como carpeta "marcada": así se procesan
            // igual que el resto; al final, en finalizar(), vuelven a verse como comprimidos normales)
        } else {
            raiz = origen.toPath();
            boolean hayZip;
            try (Stream<Path> s = Files.walk(raiz)) {
                hayZip = s.anyMatch(p -> Comprimidos.es(p.getFileName().toString()));
            }
            if (hayZip) {
                // los comprimidos de adentro también se abren (en una copia: los originales no se tocan)
                Path copia = temp.resolve("origen");
                copiarCarpeta(raiz, copia);
                raiz = copia;
                abrirInternos(copia);
            }
        }
        carpetas.clear();
        archivos.clear();
        procesables.clear();
        List<Path> todo;
        try (Stream<Path> s = Files.walk(raiz)) {
            todo = s.filter(p -> !p.equals(raiz)).sorted(Comparator.comparing(p -> raiz.relativize(p).toString().toLowerCase(Locale.ROOT))).toList();
        }
        for (Path p : todo) {
            String rel = raiz.relativize(p).toString();
            if (Files.isDirectory(p)) {
                carpetas.add(rel);
            } else {
                archivos.add(rel);
                String bajo = rel.toLowerCase(Locale.ROOT);
                if (extensiones.stream().anyMatch(bajo::endsWith)) {
                    procesables.add(rel);
                }
            }
        }
        return this;
    }

    /** Mejora 2: aplica lo que el usuario eligió en "PDF a procesar" (lista antes de guardar): el
     * orden exacto (importa para la numeración seguida) y cuáles sí se procesan. Los que no estén
     * en {@code nuevoOrden} quedan fuera de {@link #procesables} y por eso {@link #ejecutar} los
     * copia igual, sin cambios (como ya hace con lo que no es PDF). */
    void aplicarSeleccion(List<String> nuevoOrden) {
        procesables.clear();
        procesables.addAll(nuevoOrden);
    }

    /** {carpeta: [a procesar, otros]} para la vista previa (los ZIP de adentro con su nombre normal). */
    Map<String, int[]> arbol() {
        Map<String, int[]> r = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        r.put(".", new int[2]);
        for (String c : carpetas) {
            r.putIfAbsent(nombreVisible(c), new int[2]);
        }
        for (String rel : archivos) {
            String padre = new File(rel).getParent();
            String c = padre == null ? "." : nombreVisible(padre);
            int[] v = r.computeIfAbsent(c, k -> new int[2]);
            if (procesables.contains(rel)) {
                v[0]++;
            } else {
                v[1]++;
            }
        }
        return r;
    }

    String nombreOrigen() {
        String n = origen.getName();
        return esZip ? Comprimidos.base(n) : n;
    }

    // ------------------------------------------------------------ ejecutar
    interface Avance {
        void archivo(int hechos, int total, String relativo);
    }

    void ejecutar(Operacion op, Path destino, Avance avance) throws IOException {
        destinoTrabajo = destino;
        Files.createDirectories(destino);
        int total = procesables.size();
        // 1) todas las carpetas (también las vacías) y copiar lo que no se procesa
        for (String c : carpetas) {
            Files.createDirectories(destino.resolve(c));
        }
        for (String rel : archivos) {
            if (!procesables.contains(rel)) {
                copiar(raiz.resolve(rel), destino.resolve(rel));
            }
        }
        // 2) procesar
        hechos = 0;
        for (String rel : procesables) {
            if (cancelar.get()) {
                break;
            }
            if (avance != null) {
                avance.archivo(hechos, total, nombreVisible(rel));
            }
            File entrada = raiz.resolve(rel).toFile();
            File salida = destino.resolve(rel).toFile();
            Files.createDirectories(salida.toPath().getParent());
            try {
                op.aplicar(entrada, salida, null);
            } catch (Motor.ErrorProtegido e) {
                fallo(rel, "protegido", e.getMessage(), entrada, salida);
            } catch (Motor.ErrorDanado e) {
                fallo(rel, "danado", e.getMessage(), entrada, salida);
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
                fallo(rel, m.contains("password") || m.contains("encrypt") ? "protegido" : "otro",
                        String.valueOf(e.getMessage()), entrada, salida);
            }
            hechos++;
        }
        if (avance != null) {
            avance.archivo(hechos, total, "");
        }
    }

    private void fallo(String rel, String motivo, String mensaje, File entrada, File salida) throws IOException {
        copiar(entrada.toPath(), salida.toPath()); // el original queda en su lugar, sin cambios
        fallidos.add(new Fallido(rel, motivo, mensaje));
    }

    /** Con la contraseña (si la tiene): procesa de nuevo, o solo le quita la seguridad. */
    void reintentar(Fallido f, Operacion op, String clave, boolean procesar) throws IOException {
        File entrada = raiz.resolve(f.relativo).toFile();
        File salida = destinoTrabajo.resolve(f.relativo).toFile();
        if (procesar) {
            op.aplicar(entrada, salida, clave);
        } else {
            Motor.copiarSinSeguridad(entrada, salida, clave);
        }
        f.resuelto = true;
    }

    File archivoDe(Fallido f) {
        return raiz.resolve(f.relativo).toFile();
    }

    // ------------------------------------------------------------ finalizar
    /** Si el resultado va como carpeta: dónde queda al final (se arma en la carpeta temporal y se copia aquí). */
    Path destinoCarpeta;

    /**
     * Todo se arma en la carpeta temporal de Windows (que OneDrive no toca) y al final se copia ya terminado a donde
     * eligió el usuario: el ZIP listo, o la carpeta completa.
     */
    Path finalizar(File comoZipEn) throws IOException {
        cerrarZipsInternos(destinoTrabajo);
        Path r = null;
        // Mejora 4: "ZIP y carpeta" pide los dos a la vez (comoZipEn Y destinoCarpeta); "Solo ZIP" o
        // "Solo carpeta" solo traen uno de los dos.
        if (comoZipEn != null) {
            Path listo = temp.resolve("listo.zip");
            comprimirCarpeta(destinoTrabajo, listo);
            copiarConReintentos(listo, comoZipEn.toPath());
            r = comoZipEn.toPath();
        }
        if (destinoCarpeta != null) {
            copiarCarpetaConReintentos(destinoTrabajo, destinoCarpeta);
            if (r == null) {
                r = destinoCarpeta;
            }
        }
        if (r == null) {
            r = destinoTrabajo;
        }
        limpiar();
        return r;
    }

    /**
     * Copia un archivo terminado a su lugar final. Si OneDrive o Windows lo tiene ocupado un momento, espera y prueba
     * otra vez (hasta 6 veces).
     */
    static void copiarConReintentos(Path origen, Path destino) throws IOException {
        IOException ultimo = null;
        for (int i = 0; i < 6; i++) {
            try {
                Path padre = destino.toAbsolutePath().getParent();
                if (padre != null) {
                    Files.createDirectories(padre);
                }
                Files.copy(origen, destino, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException e) {
                ultimo = e;
                try {
                    Thread.sleep(1000L * (i + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw new IOException("No se pudo guardar \"" + destino.getFileName() + "\" en la carpeta \""
                + destino.toAbsolutePath().getParent() + "\".\n\nPuede que OneDrive o Windows esté usando esa carpeta en "
                + "este momento, o que no haya permiso para escribir ahí. Espere unos segundos y pruebe otra vez, o "
                + "guarde en otra carpeta (por ejemplo el Escritorio).\n\nDetalle: " + Ui.textoCorto(ultimo), ultimo);
    }

    static void copiarCarpetaConReintentos(Path desde, Path hasta) throws IOException {
        Files.createDirectories(hasta);
        List<Path> todo;
        try (Stream<Path> s = Files.walk(desde)) {
            todo = s.sorted().toList();
        }
        for (Path p : todo) {
            Path fin = hasta.resolve(desde.relativize(p).toString());
            if (Files.isDirectory(p)) {
                Files.createDirectories(fin);
            } else {
                copiarConReintentos(p, fin);
            }
        }
    }

    void limpiar() {
        if (carpetaExtraida != null) {
            // La carpeta extraída al lado del archivo original es solo de trabajo: nunca debe quedar
            // junto al comprimido original, ni cuando termina bien (finalizar() llama limpiar() al
            // final) ni cuando se cancela o se descarta la lista antes de guardar.
            borrar(carpetaExtraida);
            carpetaExtraida = null;
        }
        borrar(temp);
    }

    // ------------------------------------------------------------ ayudantes
    static String nombreVisible(String rel) {
        return rel.replace(MARCA_ZIP, "");
    }

    static void copiar(Path origen, Path destino) throws IOException {
        Files.createDirectories(destino.getParent());
        if (!origen.toAbsolutePath().normalize().equals(destino.toAbsolutePath().normalize())) {
            Files.copy(origen, destino, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    static void copiarCarpeta(Path desde, Path hasta) throws IOException {
        Files.walkFileTree(desde, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(hasta.resolve(desde.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.copy(file, hasta.resolve(desde.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static void borrar(Path p) {
        if (p == null || !Files.exists(p)) {
            return;
        }
        try (Stream<Path> s = Files.walk(p)) {
            s.sorted(Comparator.reverseOrder()).forEach(x -> x.toFile().delete());
        } catch (IOException e) {
            // se queda en temporales, no es grave
        }
    }

    /** Abre un comprimido en 'destino' y también los comprimidos que traiga adentro. */
    void abrir(Path archivo, Path destino) throws IOException {
        Comprimidos.extraer(archivo, destino, pide);
        abrirInternos(destino);
    }

    /**
     * Cada comprimido de adentro ("x.rar", "x.zip", "x.7z"...) se cambia por la carpeta "x.zip.__zip__": al final
     * vuelve a ser "x.zip". Si tiene contraseña y no se da, o está dañado, se copia tal cual y se avisa.
     */
    void abrirInternos(Path carpeta) throws IOException {
        List<Path> lista;
        try (Stream<Path> s = Files.walk(carpeta)) {
            lista = s.filter(Files::isRegularFile).filter(p -> Comprimidos.es(p.getFileName().toString())).sorted()
                    .toList();
        }
        for (Path z : lista) {
            if (!Files.exists(z)) {
                continue;
            }
            Path dest = carpetaPara(z);
            String rel = raiz != null && z.startsWith(raiz) ? raiz.relativize(z).toString() : z.getFileName().toString();
            try {
                List<Path> partes = Comprimidos.partes(z);
                abrir(z, dest);
                Files.delete(z);
                for (Path p : partes) {
                    Files.deleteIfExists(p);
                }
            } catch (Comprimidos.SinClave e) {
                borrar(dest);
                fallidos.add(new Fallido(rel, "comprimido", "tiene contraseña: se copió sin abrir"));
            } catch (IOException e) {
                borrar(dest); // dañado: se copia tal cual
                fallidos.add(new Fallido(rel, "comprimido", "no se pudo abrir: se copió tal cual"));
            }
        }
    }

    /** "x.rar" -> carpeta "x.zip.__zip__" (o "x (2).zip.__zip__" si ya hay un x.zip al lado). */
    static Path carpetaPara(Path archivo) {
        String base = Comprimidos.base(archivo.getFileName().toString());
        boolean esZip = "zip".equals(Comprimidos.extension(archivo.getFileName().toString()));
        for (int i = 1; ; i++) {
            String n = base + (i == 1 ? "" : " (" + i + ")") + ".zip";
            Path carpeta = archivo.resolveSibling(n + MARCA_ZIP);
            Path zip = archivo.resolveSibling(n);
            if (!Files.exists(carpeta) && (!Files.exists(zip) || (esZip && zip.equals(archivo)))) {
                return carpeta;
            }
        }
    }

    /** Extrae un ZIP sin contraseña sin el motor de 7-Zip (con los nombres en español bien leídos). */
    static void extraerZipSolo(Path zip, Path destino) throws IOException {
        Files.createDirectories(destino);
        try {
            extraer(zip, destino, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | ZipException e) {
            // ZIP hecho en Windows con tildes: los nombres vienen en la codificación vieja
            borrar(destino);
            Files.createDirectories(destino);
            extraer(zip, destino, Charset.forName("IBM850"));
        }
    }

    private static void extraer(Path zip, Path destino, Charset juego) throws IOException {
        try (ZipFile z = new ZipFile(zip.toFile(), juego)) {
            var entradas = z.entries();
            while (entradas.hasMoreElements()) {
                ZipEntry e = entradas.nextElement();
                String nombre = e.getName().replace('\\', '/');
                if (nombre.startsWith("/") || List.of(nombre.split("/")).contains("..")) {
                    continue; // nombres peligrosos
                }
                Path fin = destino.resolve(nombre).normalize();
                if (!fin.startsWith(destino)) {
                    continue;
                }
                if (e.isDirectory()) {
                    Files.createDirectories(fin);
                    continue;
                }
                Files.createDirectories(fin.getParent());
                try (InputStream in = z.getInputStream(e)) {
                    Files.copy(in, fin, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** Arma el ZIP de salida de un comprimido que se abrió para trabajarlo (lo usan Indexar y Girar): junta lo ya
     * procesado con todo lo demás que traía el comprimido, cierra los comprimidos de adentro, comprime en la
     * carpeta de trabajo y copia el ZIP ya terminado a la carpeta que eligió el usuario (así OneDrive no estorba
     * mientras se arma). Si ya existe uno con ese nombre, le pone " (2)", " (3)"...
     *
     * @param destino carpeta que eligió el usuario
     * @param trabajo carpeta temporal donde se arma
     * @param L el lote del comprimido abierto
     * @param marcada ruta relativa de la carpeta marcada (termina en {@link #MARCA_ZIP}) */
    static void armarZipDeSalida(Path destino, Path trabajo, Lote L, String marcada) throws IOException {
        Path m = trabajo.resolve(marcada);
        Files.createDirectories(m);
        for (String c : L.carpetas) {
            Files.createDirectories(m.resolve(c));
        }
        for (String rel : L.archivos) {
            Path t = m.resolve(rel);
            if (!Files.exists(t)) {
                copiar(L.raiz.resolve(rel), t);
            }
        }
        cerrarZipsInternos(m);
        String n = m.getFileName().toString();
        String zip = n.substring(0, n.length() - MARCA_ZIP.length());
        // el ZIP se arma en la carpeta temporal y se copia ya terminado a la carpeta elegida
        Path listo = m.resolveSibling(zip + ".listo");
        comprimirCarpeta(m, listo);
        borrar(m);
        Path relativa = trabajo.relativize(m.resolveSibling(zip));
        Path fin = destino.resolve(relativa.toString());
        for (int i = 2; Files.exists(fin); i++) {
            fin = fin.resolveSibling(zip.substring(0, zip.length() - 4) + " (" + i + ").zip");
        }
        copiarConReintentos(listo, fin);
        Files.deleteIfExists(listo);
    }

    /** Mejora: con 2+ PDF sueltos (sin comprimido) se preguntó si el resultado va en ZIP, en carpeta, o en
     * los dos. Si se pidió ZIP, lo arma a partir de lo que ya se escribió en {@code trabajoSueltos} y lo copia
     * a {@code destino} (con nombre libre, "Sueltos... (2).zip" si ya existe); si se pidió "ambos", además
     * copia la carpeta tal cual. Con "Solo carpeta" (o sin preguntar, 0 o 1 sueltos) no hace nada: ya se
     * escribió directo en destino. */
    static void finalizarSueltos(Path destino, String formatoSueltos, Path trabajoSueltos, String sufijo)
            throws IOException {
        if (trabajoSueltos == null || "carpeta".equals(formatoSueltos)) {
            return;
        }
        Path listo = trabajoSueltos.resolveSibling("sueltos" + sufijo + ".listo");
        comprimirCarpeta(trabajoSueltos, listo);
        String base = "Sueltos" + sufijo;
        Path fin = destino.resolve(base + ".zip");
        for (int i = 2; Files.exists(fin); i++) {
            fin = destino.resolve(base + " (" + i + ").zip");
        }
        copiarConReintentos(listo, fin);
        Files.deleteIfExists(listo);
        if ("ambos".equals(formatoSueltos)) {
            copiarCarpetaConReintentos(trabajoSueltos, destino);
        }
    }

    /** Lo contrario: cada carpeta "x.zip.__zip__" vuelve a ser "x.zip" (de adentro hacia afuera).
     * Solo las de ADENTRO de {@code carpeta}: si {@code carpeta} misma termina en MARCA_ZIP (como pasa al
     * armar el ZIP final de Indexar), no se incluye, o se cerraría y se borraría a sí misma antes de tiempo
     * (ese era el error "No se encontró …_indexado.zip.__zip__"). */
    static void cerrarZipsInternos(Path carpeta) throws IOException {
        if (carpeta == null || !Files.isDirectory(carpeta)) {
            return;
        }
        List<Path> marcadas;
        try (Stream<Path> s = Files.walk(carpeta)) {
            marcadas = new ArrayList<>(s.filter(p -> !p.equals(carpeta)).filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().endsWith(MARCA_ZIP)).toList());
        }
        marcadas.sort(Comparator.comparingInt(p -> -p.getNameCount()));
        for (Path m : marcadas) {
            String n = m.getFileName().toString();
            Path zip = m.resolveSibling(n.substring(0, n.length() - MARCA_ZIP.length()));
            comprimirCarpeta(m, zip);
            borrar(m);
        }
    }

    static void comprimirCarpeta(Path carpeta, Path zip) throws IOException {
        Path tmp = zip.resolveSibling(zip.getFileName() + ".tmp_pdfsam");
        List<Path> todo;
        try (Stream<Path> s = Files.walk(carpeta)) {
            todo = s.filter(p -> !p.equals(carpeta)).sorted().toList();
        }
        try (OutputStream o = Files.newOutputStream(tmp); ZipOutputStream z = new ZipOutputStream(o)) {
            for (Path p : todo) {
                String rel = carpeta.relativize(p).toString().replace(File.separatorChar, '/');
                if (Files.isDirectory(p)) {
                    boolean vacia;
                    try (Stream<Path> h = Files.list(p)) {
                        vacia = h.findAny().isEmpty();
                    }
                    if (vacia) {
                        z.putNextEntry(new ZipEntry(rel + "/"));
                        z.closeEntry();
                    }
                    continue;
                }
                z.putNextEntry(new ZipEntry(rel));
                Files.copy(p, z);
                z.closeEntry();
            }
        }
        Files.move(tmp, zip, StandardCopyOption.REPLACE_EXISTING);
    }

    /** "C:/x/nombre" -> "C:/x/nombre (2)" si ya existe. */
    static Path nombreLibre(Path p) {
        if (!Files.exists(p)) {
            return p;
        }
        String n = p.getFileName().toString();
        for (int i = 2; ; i++) {
            Path q = p.resolveSibling(n + " (" + i + ")");
            if (!Files.exists(q)) {
                return q;
            }
        }
    }
}
