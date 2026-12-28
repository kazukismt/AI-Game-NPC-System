package ainpc.model;

public record Shop(int bread, int potion, int gold, int breadOwned, int potionsOwned) {
    public static Shop initial() {
        return new Shop(8, 3, 20, 0, 0);
    }

    /** The tool can preview a purchase without changing the current shop. */
    public Shop buy(String item, int quantity) {
        if (quantity < 1)
            throw new IllegalArgumentException("Quantity must be positive.");
        int stock = switch (item) {
            case "bread" -> bread;
            case "potion" -> potion;
            default -> throw new IllegalArgumentException("Unknown item.");
        };
        if (quantity > stock)
            throw new IllegalArgumentException("Not enough stock.");
        int cost = quantity * (item.equals("bread") ? 2 : 8);
        if (cost > gold)
            throw new IllegalArgumentException("Not enough gold.");
        return item.equals("bread")
                ? new Shop(bread - quantity, potion, gold - cost, breadOwned + quantity, potionsOwned)
                : new Shop(bread, potion - quantity, gold - cost, breadOwned, potionsOwned + quantity);
    }

    public String summary() {
        return "Stock: bread=" + bread + " (2 gold), potion=" + potion + " (8 gold). "
                + "Player: gold=" + gold + ", bread=" + breadOwned + ", potion=" + potionsOwned + ".";
    }
}
