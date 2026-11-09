package dev.e2e.desktop;

/** Common UIA control types expressed as the native CLI's normalized semantic roles. */
public enum DesktopControlType {
    BUTTON("button"), EDIT("textfield"), CHECK_BOX("checkbox"), COMBO_BOX("combobox"),
    RADIO_BUTTON("radiobutton"), TEXT("statictext"), WINDOW("window"), GROUP("group"),
    LIST("listbox"), LIST_ITEM("option"), TREE_ITEM("treeitem"), TAB_ITEM("tab"), SLIDER("slider");
    private final String role;
    DesktopControlType(String role) { this.role = role; }
    public String role() { return role; }
}
