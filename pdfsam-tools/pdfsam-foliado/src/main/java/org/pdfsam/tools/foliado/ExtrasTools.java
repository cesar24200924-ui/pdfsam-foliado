/*
 * Foliar e Indexar para PDFsam Basic.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.pdfsam.tools.foliado;

import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.layout.Pane;
import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.javafx.FontIcon;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.model.tool.Tool;
import org.pdfsam.model.tool.ToolCategory;
import org.pdfsam.model.tool.ToolDescriptor;
import org.pdfsam.model.tool.ToolInputOutputType;
import org.pdfsam.model.tool.ToolPriority;

import java.util.function.Supplier;

import static org.pdfsam.model.tool.ToolDescriptorBuilder.builder;

/**
 * Las herramientas extra (las del motor extra), cada una con su lugar en el menú. Cada clase de aquí adentro es una
 * herramienta para PDFsam (se registran en module-info y en META-INF/services).
 */
public final class ExtrasTools {
    private ExtrasTools() {
    }

    /** Lo común de todas: nombre, descripción, ícono y la pantalla (que se arma la primera vez que se abre). */
    abstract static class Base implements Tool {
        private final String id;
        private final ToolDescriptor descriptor;
        private final Ikon icono;
        private final Supplier<Pane> fabrica;
        private Pane panel;

        Base(String id, String nombre, String descripcion, ToolCategory categoria, Ikon icono, Supplier<Pane> fabrica) {
            this.id = id;
            this.icono = icono;
            this.fabrica = fabrica;
            this.descriptor = builder().category(categoria)
                    .inputTypes(ToolInputOutputType.MULTIPLE_PDF, ToolInputOutputType.SINGLE_PDF).name(nombre)
                    .description(descripcion).priority(ToolPriority.DEFAULT.getPriority()).build();
        }

        @Override
        public ToolDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public synchronized Pane panel() {
            if (panel == null) {
                panel = fabrica.get();
            }
            return panel;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public Node graphic() {
            var icon = new FontIcon(icono);
            icon.getStyleClass().addAll(descriptor().category().styleClass(), "tool-icon");
            icon.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
            return icon;
        }
    }

    // ------------------------------------------------------------ unir, separar
    public static final class UnirOrganizar extends Base {
        public UnirOrganizar() {
            super("extra-unir", "Unir y organizar", "Agrega varios PDF y ve TODAS sus hojas juntas: las acomoda "
                    + "arrastrándolas con el ratón (de un PDF al medio de otro, la 10 al lugar 1...), las gira o quita, "
                    + "y las guarda en un solo PDF.", ToolCategory.MERGE, UniconsLine.LAYER_GROUP, UnirOrganizarPanel::new);
        }
    }

    public static final class Separar extends Base {
        public Separar() {
            super("extra-separar", "Separar por texto", "Parte un PDF grande cada vez que aparece un RTN (o el texto "
                    + "que usted diga); cada archivo se llama con lo encontrado. Todos en un ZIP.", ToolCategory.SPLIT,
                    UniconsLine.FILE_SEARCH_ALT, SepararPanel::new);
        }
    }

    // ------------------------------------------------------------ editar
    public static final class Comprimir extends Base {
        public Comprimir() {
            super("extra-comprimir", "Comprimir PDF", "Baja el peso del PDF reduciendo las imágenes (baja, media, alta "
                    + "o \"que quede en X MB\"). El texto no pierde calidad.", ToolCategory.EDIT, UniconsLine.COMPRESS_ALT,
                    ExtrasSimples.Comprimir::new);
        }
    }

    public static final class Proteger extends Base {
        public Proteger() {
            super("extra-proteger", "Proteger PDF", "Pone contraseña al PDF y decide qué se permite (imprimir, copiar, "
                    + "modificar).", ToolCategory.EDIT, UniconsLine.LOCK, ExtrasSimples.Proteger::new);
        }
    }

    public static final class Desproteger extends Base {
        public Desproteger() {
            super("extra-desproteger", "Quitar contraseña", "Quita la contraseña y las restricciones (imprimir, "
                    + "copiar...) de un PDF.", ToolCategory.EDIT, UniconsLine.UNLOCK, ExtrasSimples.Desproteger::new);
        }
    }

    public static final class QuitarLinks extends Base {
        public QuitarLinks() {
            super("extra-links", "Quitar links", "Quita los links a páginas de internet (y si quiere, los internos y "
                    + "a archivos). La hoja se ve igual.", ToolCategory.EDIT, UniconsLine.LINK_BROKEN,
                    ExtrasSimples.QuitarLinks::new);
        }
    }

    public static final class Reparar extends Base {
        public Reparar() {
            super("extra-reparar", "Reparar PDF", "Intenta rescatar un PDF que no abre, sale con error o se ve "
                    + "incompleto.", ToolCategory.EDIT, UniconsLine.WRENCH, ExtrasSimples.Reparar::new);
        }
    }

    public static final class Propiedades extends Base {
        public Propiedades() {
            super("extra-propiedades", "Propiedades", "Ve y cambia título, autor, asunto... y borra los datos ocultos "
                    + "antes de enviar el PDF.", ToolCategory.EDIT, UniconsLine.INFO_CIRCLE, PropiedadesPanel::new);
        }
    }

    public static final class LimpiarDatos extends Base {
        public LimpiarDatos() {
            super("extra-limpiar", "Limpiar datos ocultos", "Borra autor, programa, fechas, adjuntos ocultos y código "
                    + "del PDF. Las hojas se ven igual.", ToolCategory.EDIT, UniconsLine.BRUSH_ALT,
                    ExtrasSimples.LimpiarDatos::new);
        }
    }

    public static final class Recortar extends Base {
        public Recortar() {
            super("extra-recortar", "Recortar márgenes", "Dibuja con el ratón la zona que se queda, o quita los "
                    + "bordes blancos solo (también en carpetas).", ToolCategory.EDIT, UniconsLine.CROP_ALT,
                    RecortarPanel::new);
        }
    }

    public static final class Anotar extends Base {
        public Anotar() {
            super("extra-anotar", "Editar y anotar", "Resaltar, subrayar, tachar, notas, cuadros de texto, rectángulos y "
                    + "corregir texto. Todo se ve antes de guardar.", ToolCategory.EDIT, UniconsLine.EDIT_ALT,
                    AnotarPanel::new);
        }
    }

    public static final class Firmas extends Base {
        public Firmas() {
            super("extra-firmas", "Firmas y sellos", "Pone la imagen de una firma o un sello sobre la hoja con un clic; "
                    + "se mueve y se agranda con el ratón.", ToolCategory.EDIT, UniconsLine.PEN, FirmasPanel::new);
        }
    }

    public static final class Formulario extends Base {
        public Formulario() {
            super("extra-formulario", "Llenar formulario", "Llena las casillas de un formulario PDF y, si quiere, lo "
                    + "\"aplana\" para que ya no se pueda cambiar.", ToolCategory.EDIT, UniconsLine.CLIPBOARD_NOTES,
                    FormularioPanel::new);
        }
    }

    // ------------------------------------------------------------ convertir
    public static final class Ocr extends Base {
        static final String ID = "extra-ocr";

        public Ocr() {
            super(ID, "OCR (leer escaneados)", "Reconoce las letras de los PDF escaneados (fotos de hojas) para que se "
                    + "puedan buscar con Ctrl+F y copiar.", ToolCategory.CONVERT, UniconsLine.SEARCH_ALT,
                    ExtrasSimples.Ocr::new);
        }
    }

    public static final class PdfAWord extends Base {
        public PdfAWord() {
            super("extra-word", "PDF a Word", "Convierte el PDF en un documento de Word que se puede editar.",
                    ToolCategory.CONVERT, UniconsLine.FILE_ALT, ExtrasSimples.PdfAWord::new);
        }
    }

    public static final class PdfAExcel extends Base {
        public PdfAExcel() {
            super("extra-excel", "PDF a Excel", "Pasa las tablas de cada hoja a Excel; los montos quedan como números.",
                    ToolCategory.CONVERT, UniconsLine.FILE_ALT, ExtrasSimples.PdfAExcel::new);
        }
    }

    public static final class PdfAImagen extends Base {
        public PdfAImagen() {
            super("extra-imagen", "PDF a imagen", "Guarda cada hoja como imagen (JPG o PNG), todas en un ZIP.",
                    ToolCategory.CONVERT, UniconsLine.IMAGE, ExtrasSimples.PdfAImagen::new);
        }
    }

    public static final class ImagenAPdf extends Base {
        public ImagenAPdf() {
            super("extra-imagenes", "Imagen a PDF", "Junta fotos o imágenes en un PDF: las ordena arrastrándolas y las "
                    + "gira.", ToolCategory.CONVERT, UniconsLine.IMAGES, () -> new ImagenesPanel(false));
        }
    }

    public static final class Escanear extends Base {
        public Escanear() {
            super("extra-escanear", "Escanear fotos", "Fotos del celular a un PDF que parece escaneado: recorta el "
                    + "papel solo y lo deja en gris o en blanco y negro.", ToolCategory.CONVERT, UniconsLine.CAMERA,
                    () -> new ImagenesPanel(true));
        }
    }

    public static final class OfficeAPdf extends Base {
        public OfficeAPdf() {
            super("extra-office", "Word / Excel a PDF", "Convierte documentos de Word, Excel y PowerPoint a PDF con el "
                    + "Office de esta computadora.", ToolCategory.CONVERT, UniconsLine.FILE_EXPORT,
                    ExtrasSimples.OfficeAPdf::new);
        }
    }

    // ------------------------------------------------------------ otras
    public static final class Comparar extends Base {
        public Comparar() {
            super("extra-comparar", "Comparar PDF", "Compara dos versiones de un PDF: qué cambió, con colores, "
                    + "números/montos/fechas aparte, informe PDF y Excel.", ToolCategory.OTHER, UniconsLine.EXCHANGE,
                    CompararPanel::new);
        }
    }

    public static final class Leer extends Base {
        public Leer() {
            super("extra-leer", "Leer en voz alta", "Lee el PDF con las voces de Windows marcando lo que suena, y lo "
                    + "guarda como MP3.", ToolCategory.OTHER, UniconsLine.VOLUME_UP, LeerPanel::new);
        }
    }
}
