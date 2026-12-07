/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * El "motor extra": las herramientas nuevas (Comprimir, OCR, PDF a Word, Leer en voz alta, Comparar...) usan un
 * motor hecho en Python que viene dentro del programa, en la carpeta {@code motor} (al lado de {@code Manual}).
 * Esta clase lo arranca y le pasa los pedidos (ver {@code servidor.py}).
 * <p>
 * Cada trabajo largo usa su propio motor ({@link #abrir()}), que se cierra al terminar; así "Cancelar" solo tiene
 * que cerrarlo. Las consultas rápidas de las pantallas (cuántos links hay, las propiedades...) usan uno compartido
 * ({@link #consultas()}).
 */
final class MotorExtra implements AutoCloseable {

    /** El motor contestó con un error. {@code tipo} es el nombre del error en el motor (p. ej. ErrorProtegido). */
    static final class ErrorMotor extends IOException {
        final String tipo;

        ErrorMotor(String mensaje, String tipo) {
            super(mensaje);
            this.tipo = tipo == null ? "" : tipo;
        }
    }

    /** No está el motor (no vino con el programa o falta Python). */
    static final class SinMotor extends IOException {
        SinMotor(String m) {
            super(m);
        }
    }

    /** Motores que se quedan abiertos para usarlos varias veces (consultas de las pantallas, lotes). */
    private static final Map<String, MotorExtra> COMPARTIDOS = new ConcurrentHashMap<>();

    static {
        // al cerrar el programa, se cierran también los motores (que no queden abiertos en Windows)
        Runtime.getRuntime().addShutdownHook(new Thread(() -> COMPARTIDOS.values().forEach(MotorExtra::close),
                "motor-extra-cierre"));
    }

    private final Process proceso;
    private final BufferedWriter entrada;
    private final AtomicLong ids = new AtomicLong();
    private final Map<Long, BlockingQueue<Map<String, Object>>> pendientes = new ConcurrentHashMap<>();
    private final Deque<String> errores = new ArrayDeque<>();
    private volatile boolean cerrado;

    private MotorExtra(Process p) {
        this.proceso = p;
        this.entrada = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8));
        Thread lector = new Thread(this::leer, "motor-extra-lector");
        lector.setDaemon(true);
        lector.start();
        Thread err = new Thread(this::leerErrores, "motor-extra-errores");
        err.setDaemon(true);
        err.start();
    }

    // ------------------------------------------------------------------ dónde está
    /** La carpeta del programa (la que tiene app, runtime, Manual y motor). */
    static File carpetaPrograma() {
        String exe = System.getProperty("jpackage.app-path");
        if (exe != null && !exe.isBlank()) {
            File f = new File(exe).getAbsoluteFile().getParentFile();
            if (f != null) {
                return f;
            }
        }
        try {
            File jar = new File(MotorExtra.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            // .../app/mods/pdfsam-foliado.jar -> ...
            File p = jar.getParentFile();
            for (int k = 0; k < 3 && p != null; k++) {
                if (new File(p, "motor").isDirectory()) {
                    return p;
                }
                p = p.getParentFile();
            }
        } catch (Exception e) {
            // nada
        }
        return new File(System.getProperty("user.dir"));
    }

    /** La carpeta del motor (con servidor.py). */
    static File carpetaMotor() {
        String env = System.getenv("MOTORPDF_CARPETA");
        if (env != null && new File(env, "servidor.py").isFile()) {
            return new File(env);
        }
        File f = new File(carpetaPrograma(), "motor");
        if (new File(f, "servidor.py").isFile()) {
            return f;
        }
        // mientras se programa o en las pruebas: el código fuente del motor
        for (String rel : List.of("src/main/motor", "pdfsam-tools/pdfsam-foliado/src/main/motor")) {
            File d = new File(System.getProperty("user.dir"), rel);
            if (new File(d, "servidor.py").isFile()) {
                return d;
            }
        }
        return f;
    }

    /** El Python que se usa: el que viene con el programa, o el de la computadora (pruebas). */
    static List<String> python(File carpeta) {
        String env = System.getenv("MOTORPDF_PYTHON");
        if (env != null && !env.isBlank()) {
            return List.of(env);
        }
        for (String n : List.of("python.exe", "pythonw.exe", "python/python.exe")) {
            File p = new File(carpeta, n);
            if (p.isFile()) {
                return List.of(p.getAbsolutePath());
            }
        }
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        return List.of(win ? "python" : "python3");
    }

    /** ¿Está el motor? null si sí; si no, por qué (en palabras sencillas). */
    static String porQueNoHay() {
        File c = carpetaMotor();
        if (!new File(c, "servidor.py").isFile()) {
            return "No se encontró la carpeta \"motor\" del programa (debe estar al lado de la carpeta \"Manual\"). "
                    + "Vuelva a descomprimir el programa completo.";
        }
        return null;
    }

    // ------------------------------------------------------------------ arrancar y cerrar
    /** Arranca un motor nuevo para un trabajo. Hay que cerrarlo al terminar (try-with-resources). */
    static MotorExtra abrir() throws IOException {
        String falta = porQueNoHay();
        if (falta != null) {
            throw new SinMotor(falta);
        }
        File c = carpetaMotor();
        List<String> cmd = new ArrayList<>(python(c));
        cmd.add("-X");
        cmd.add("utf8");
        cmd.add("-u");
        cmd.add(new File(c, "servidor.py").getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(c);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8", "1");
        pb.environment().remove("PYTHONHOME");
        try {
            return new MotorExtra(pb.start());
        } catch (IOException e) {
            throw new SinMotor("No se pudo arrancar el motor de las herramientas extra (Python): " + e.getMessage());
        }
    }

    /**
     * Un motor que se queda abierto con ese nombre (se arranca la primera vez, y otra vez si se cerró). Sirve para
     * las consultas rápidas de las pantallas ("consultas") y para los lotes ("lote"), así no se arranca Python por
     * cada archivo.
     */
    static MotorExtra compartido(String nombre) throws IOException {
        synchronized (COMPARTIDOS) {
            MotorExtra m = COMPARTIDOS.get(nombre);
            if (m == null || !m.vivo()) {
                m = abrir();
                COMPARTIDOS.put(nombre, m);
            }
            return m;
        }
    }

    /** Una consulta rápida (cuántos links tiene, las propiedades...) con el motor compartido "consultas". */
    static Object consultar(String fn, Map<String, Object> args) throws IOException {
        return compartido("consultas").llamar(fn, args, null);
    }

    boolean vivo() {
        return !cerrado && proceso.isAlive();
    }

    /** Se cierra: si estaba trabajando, se corta (para Cancelar). */
    @Override
    public void close() {
        if (cerrado) {
            return;
        }
        cerrado = true;
        try {
            entrada.close();
        } catch (IOException e) {
            // nada
        }
        proceso.descendants().forEach(ProcessHandle::destroyForcibly);
        proceso.destroyForcibly();
        avisarATodos("El motor se cerró.");
    }

    /** Termina bien: espera a que acabe lo que esté haciendo y se cierra. */
    void terminar() {
        if (cerrado) {
            return;
        }
        try {
            entrada.close();
            proceso.waitFor(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            // nada
        }
        close();
    }

    // ------------------------------------------------------------------ pedidos
    /**
     * Pide algo al motor y espera la respuesta. 'avance' (puede ser null) recibe el avance y, si se cancela, se
     * cierra el motor y se lanza {@link Dividir.Cancelado}.
     */
    Object llamar(String fn, Map<String, Object> args, Ui.Progreso avance) throws IOException {
        return llamar(fn, args, avance, null);
    }

    /**
     * Igual, con 'mensajes' para avisos especiales que manda el motor mientras trabaja (por ejemplo qué trozo está
     * leyendo en voz alta).
     */
    Object llamar(String fn, Map<String, Object> args, Ui.Progreso avance, Consumer<Map<String, Object>> mensajes)
            throws IOException {
        if (cerrado) {
            throw new IOException("El motor ya se cerró.");
        }
        long id = ids.incrementAndGet();
        BlockingQueue<Map<String, Object>> cola = new LinkedBlockingQueue<>();
        pendientes.put(id, cola);
        try {
            String linea = Json.escribir(Json.mapa("id", id, "fn", fn, "args", args == null ? Map.of() : args));
            synchronized (entrada) {
                entrada.write(linea);
                entrada.write('\n');
                entrada.flush();
            }
            while (true) {
                if (avance != null && avance.cancelado()) {
                    close();
                    throw new Dividir.Cancelado();
                }
                Map<String, Object> m = cola.poll(150, TimeUnit.MILLISECONDS);
                if (m == null) {
                    if (!proceso.isAlive() && cola.isEmpty()) {
                        throw new IOException("El motor se detuvo sin terminar." + ultimoError());
                    }
                    continue;
                }
                if (m.containsKey("avance")) {
                    if (avance != null) {
                        List<Object> a = Json.comoLista(m.get("avance"));
                        double h = a.size() > 0 ? Json.numero(a.get(0), 0) : 0;
                        double t = a.size() > 1 ? Json.numero(a.get(1), 0) : 0;
                        String txt = a.size() > 2 ? Json.texto(a.get(2)) : "";
                        if (t > 1 && !txt.toLowerCase().contains(" de ")) {
                            String hoja = "Hoja " + (long) Math.min(t, Math.max(1, h)) + " de " + (long) t;
                            txt = txt.isEmpty() ? hoja : hoja + " · " + txt;
                        }
                        avance.poner(t > 0 ? Math.min(1, h / t) : -1, txt.isEmpty() ? null : txt);
                    }
                } else if (m.containsKey("aviso")) {
                    if (mensajes != null) {
                        mensajes.accept(Json.comoMapa(m.get("aviso")));
                    }
                } else if (m.containsKey("error")) {
                    throw new ErrorMotor(traducir(Json.texto(m.get("error")), Json.texto(m.get("tipo"))),
                            Json.texto(m.get("tipo")));
                } else if (m.containsKey("cerrado")) {
                    throw new IOException(Json.texto(m.get("cerrado")) + ultimoError());
                } else {
                    return m.get("ok");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            close();
            throw new Dividir.Cancelado();
        } catch (IOException e) {
            if (!(e instanceof ErrorMotor) && !(e instanceof Dividir.Cancelado) && !proceso.isAlive()) {
                throw new IOException(e.getMessage() + ultimoError(), e);
            }
            throw e;
        } finally {
            pendientes.remove(id);
        }
    }

    /** Los errores del motor, en palabras sencillas. */
    static String traducir(String m, String tipo) {
        String t = m == null ? "" : m;
        switch (tipo == null ? "" : tipo) {
        case "ErrorProtegido":
            return t.isBlank() ? "El PDF tiene contraseña." : t;
        case "ErrorDanado":
            return t.isBlank() ? "El PDF parece dañado y no se pudo abrir." : t;
        case "Cancelado":
            return "Se canceló.";
        case "FileNotFoundError":
            return "No se encontró el archivo. " + t;
        case "PermissionError":
            return "No se pudo guardar: el archivo está abierto en otro programa o no hay permiso en esa carpeta. "
                    + "Ciérrelo o elija otra carpeta.\n\n" + t;
        case "ModuleNotFoundError":
        case "ImportError":
            return "Al motor de las herramientas extra le falta una pieza (" + t + "). Vuelva a descomprimir el "
                    + "programa completo.";
        default:
            return t;
        }
    }

    // ------------------------------------------------------------------ hilos que leen
    private void leer() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(proceso.getInputStream(),
                StandardCharsets.UTF_8))) {
            String linea;
            while ((linea = r.readLine()) != null) {
                Object o;
                try {
                    o = Json.leer(linea);
                } catch (RuntimeException e) {
                    continue;
                }
                Map<String, Object> m = Json.comoMapa(o);
                Object id = m.get("id");
                if (id instanceof Number n) {
                    BlockingQueue<Map<String, Object>> cola = pendientes.get(n.longValue());
                    if (cola != null) {
                        cola.add(m);
                    }
                }
            }
        } catch (IOException e) {
            // el motor se cerró
        }
        avisarATodos("El motor se detuvo sin terminar.");
    }

    private void leerErrores() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(proceso.getErrorStream(),
                StandardCharsets.UTF_8))) {
            String linea;
            while ((linea = r.readLine()) != null) {
                synchronized (errores) {
                    errores.addLast(linea);
                    while (errores.size() > 30) {
                        errores.removeFirst();
                    }
                }
            }
        } catch (IOException e) {
            // nada
        }
    }

    private void avisarATodos(String texto) {
        for (BlockingQueue<Map<String, Object>> c : pendientes.values()) {
            c.add(Json.mapa("cerrado", texto));
        }
    }

    private String ultimoError() {
        synchronized (errores) {
            if (errores.isEmpty()) {
                return "";
            }
            List<String> l = new ArrayList<>(errores);
            return "\n\nDetalle: " + String.join("\n", l.subList(Math.max(0, l.size() - 4), l.size()));
        }
    }
}
