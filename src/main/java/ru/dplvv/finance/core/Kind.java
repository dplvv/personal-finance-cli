package ru.dplvv.finance.core;

// Доход и расход могут иметь одноимённые, но независимые категории.
public enum Kind {
    INCOME("Доход"),
    EXPENSE("Расход");

    private final String label;

    Kind(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
