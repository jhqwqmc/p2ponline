package cn.gtemc.p2ponline.client;

public interface MenuView extends RoomPanel.Bridge {
    void clearButtons();

    // Filtering the guest list must preserve the caret and selection
    void clearButtonsKeepingInput();

    void addButton(RoomPanel.Control control, Runnable action);

    void addInput(RoomPanel.Control control);

    String inputValue();
}
