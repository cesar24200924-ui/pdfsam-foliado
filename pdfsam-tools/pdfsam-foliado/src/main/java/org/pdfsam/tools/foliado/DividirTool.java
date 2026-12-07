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
import org.kordamp.ikonli.javafx.FontIcon;
import org.kordamp.ikonli.unicons.UniconsLine;
import org.pdfsam.model.tool.Tool;
import org.pdfsam.model.tool.ToolCategory;
import org.pdfsam.model.tool.ToolDescriptor;
import org.pdfsam.model.tool.ToolInputOutputType;
import org.pdfsam.model.tool.ToolPriority;

import static org.pdfsam.model.tool.ToolDescriptorBuilder.builder;

/**
 * Herramienta "Dividir por tamaño (MB)", traída de otro programa del usuario. Es aparte del "Dividir por tamaño" de fábrica de
 * PDFsam: quedan los dos.
 */
public class DividirTool implements Tool {

    static final String TOOL_ID = "dividir-tamano";

    private final ToolDescriptor descriptor = builder().category(ToolCategory.OTHER)
            .inputTypes(ToolInputOutputType.SINGLE_PDF).name("Dividir por MB")
            .description("Divide un PDF en partes que no pasen de los MB que usted diga (por ejemplo 10 MB para "
                    + "mandarlo por correo). Cada parte queda lo más llena posible, se revisa su peso real y todas "
                    + "van juntas en un ZIP: \"nombre parte 1.pdf\", \"nombre parte 2.pdf\"…")
            .priority(ToolPriority.HIGH.getPriority()).build();

    private DividirPanel panel;

    @Override
    public ToolDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public synchronized Pane panel() {
        if (panel == null) {
            panel = new DividirPanel();
        }
        return panel;
    }

    @Override
    public String id() {
        return TOOL_ID;
    }

    @Override
    public Node graphic() {
        var icon = new FontIcon(UniconsLine.BALANCE_SCALE);
        icon.getStyleClass().addAll(this.descriptor().category().styleClass(), "tool-icon");
        icon.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        return icon;
    }
}
