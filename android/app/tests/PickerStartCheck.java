package io.github.zakuro.android;

/** Host check of when opening the picker goes straight into a game (GamePicker.startsStraightIntoGame). */
public final class PickerStartCheck {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public static void main(String[] args) {
        // the switch off: the picker shows, whatever is installed
        check(!GamePicker.startsStraightIntoGame(false, false, true, false), "Switch off with a last game must show the picker");
        check(!GamePicker.startsStraightIntoGame(false, false, false, false), "Switch off with no last game must show the picker");
        // the switch on: the last game starts, unless the menu asked to choose or there is none
        check(GamePicker.startsStraightIntoGame(false, false, true, true), "Switch on starts the last game");
        check(!GamePicker.startsStraightIntoGame(false, true, true, true), "Return to game picker must show the picker");
        check(!GamePicker.startsStraightIntoGame(false, false, false, true), "No last game shows the picker");
        // a home-screen icon always starts its game
        check(GamePicker.startsStraightIntoGame(true, false, true, false), "Icon starts with the switch off");
        check(GamePicker.startsStraightIntoGame(true, false, false, false), "Icon starts without a last game");
        System.out.println("PickerStartCheck passed");
    }
}
