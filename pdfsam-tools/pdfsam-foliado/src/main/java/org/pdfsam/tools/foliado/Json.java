/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON mínimo para hablar con el motor extra (sin librerías de afuera). Lee y escribe: textos, números, sí/no,
 * nulo, listas (List) y diccionarios (Map con claves de texto).
 */
final class Json {
    private Json() {
    }

    // ------------------------------------------------------------------ escribir
    static String escribir(Object v) {
        StringBuilder sb = new StringBuilder();
        escribir(v, sb);
        return sb.toString();
    }

    private static void escribir(Object v, StringBuilder sb) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            texto(s, sb);
        } else if (v instanceof Boolean || v instanceof Integer || v instanceof Long || v instanceof Short) {
            sb.append(v);
        } else if (v instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                sb.append("null");
            } else if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append((long) d);
            } else {
                sb.append(d);
            }
        } else if (v instanceof java.io.File f) {
            texto(f.getAbsolutePath(), sb);
        } else if (v instanceof Map<?, ?> m) {
            sb.append('{');
            boolean primero = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!primero) {
                    sb.append(',');
                }
                primero = false;
                texto(String.valueOf(e.getKey()), sb);
                sb.append(':');
                escribir(e.getValue(), sb);
            }
            sb.append('}');
        } else if (v instanceof Collection<?> c) {
            sb.append('[');
            boolean primero = true;
            for (Object x : c) {
                if (!primero) {
                    sb.append(',');
                }
                primero = false;
                escribir(x, sb);
            }
            sb.append(']');
        } else if (v instanceof Object[] arr) {
            escribir(List.of(arr), sb);
        } else if (v instanceof int[] arr) {
            List<Integer> l = new ArrayList<>();
            for (int x : arr) {
                l.add(x);
            }
            escribir(l, sb);
        } else if (v instanceof double[] arr) {
            List<Double> l = new ArrayList<>();
            for (double x : arr) {
                l.add(x);
            }
            escribir(l, sb);
        } else {
            texto(String.valueOf(v), sb);
        }
    }

    private static void texto(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
            case '"' -> sb.append("\\\"");
            case '\\' -> sb.append("\\\\");
            case '\n' -> sb.append("\\n");
            case '\r' -> sb.append("\\r");
            case '\t' -> sb.append("\\t");
            default -> {
                if (c < 0x20) {
                    sb.append(String.format("\\u%04x", (int) c));
                } else {
                    sb.append(c);
                }
            }
            }
        }
        sb.append('"');
    }

    // ------------------------------------------------------------------ leer
    static Object leer(String s) {
        Lector l = new Lector(s);
        l.espacios();
        Object v = l.valor();
        l.espacios();
        if (l.i != s.length()) {
            throw new IllegalArgumentException("JSON con algo de más en la posición " + l.i);
        }
        return v;
    }

    private static final class Lector {
        final String s;
        int i;

        Lector(String s) {
            this.s = s;
        }

        void espacios() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        Object valor() {
            espacios();
            if (i >= s.length()) {
                throw new IllegalArgumentException("JSON incompleto");
            }
            char c = s.charAt(i);
            switch (c) {
            case '{':
                return objeto();
            case '[':
                return lista();
            case '"':
                return cadena();
            case 't':
                palabra("true");
                return Boolean.TRUE;
            case 'f':
                palabra("false");
                return Boolean.FALSE;
            case 'n':
                palabra("null");
                return null;
            default:
                return numero();
            }
        }

        void palabra(String p) {
            if (!s.startsWith(p, i)) {
                throw new IllegalArgumentException("JSON raro en la posición " + i);
            }
            i += p.length();
        }

        Map<String, Object> objeto() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            espacios();
            if (s.charAt(i) == '}') {
                i++;
                return m;
            }
            while (true) {
                espacios();
                String k = cadena();
                espacios();
                if (s.charAt(i) != ':') {
                    throw new IllegalArgumentException("Falta ':' en la posición " + i);
                }
                i++;
                m.put(k, valor());
                espacios();
                char c = s.charAt(i++);
                if (c == '}') {
                    return m;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("Falta ',' en la posición " + (i - 1));
                }
            }
        }

        List<Object> lista() {
            List<Object> l = new ArrayList<>();
            i++;
            espacios();
            if (s.charAt(i) == ']') {
                i++;
                return l;
            }
            while (true) {
                l.add(valor());
                espacios();
                char c = s.charAt(i++);
                if (c == ']') {
                    return l;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("Falta ',' en la posición " + (i - 1));
                }
            }
        }

        String cadena() {
            if (s.charAt(i) != '"') {
                throw new IllegalArgumentException("Se esperaba un texto en la posición " + i);
            }
            i++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    char e = s.charAt(i++);
                    switch (e) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                    }
                    default -> sb.append(e);
                    }
                } else {
                    sb.append(c);
                }
            }
        }

        Number numero() {
            int ini = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            String n = s.substring(ini, i);
            if (n.isEmpty()) {
                throw new IllegalArgumentException("JSON raro en la posición " + ini);
            }
            if (n.contains(".") || n.contains("e") || n.contains("E")) {
                return Double.parseDouble(n);
            }
            try {
                return Long.parseLong(n);
            } catch (NumberFormatException e) {
                return Double.parseDouble(n);
            }
        }
    }

    // ------------------------------------------------------------------ ayudas para leer resultados
    static Map<String, Object> mapa(Object... claveValor) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int k = 0; k + 1 < claveValor.length; k += 2) {
            m.put(String.valueOf(claveValor[k]), claveValor[k + 1]);
        }
        return m;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> comoMapa(Object v) {
        return v instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    static List<Object> comoLista(Object v) {
        return v instanceof List<?> l ? (List<Object>) l : new ArrayList<>();
    }

    static long entero(Object v, long normal) {
        return v instanceof Number n ? n.longValue() : normal;
    }

    static double numero(Object v, double normal) {
        return v instanceof Number n ? n.doubleValue() : normal;
    }

    static String texto(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    static boolean si(Object v) {
        return Boolean.TRUE.equals(v);
    }
}
