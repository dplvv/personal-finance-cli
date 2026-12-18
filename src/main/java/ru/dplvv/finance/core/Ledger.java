package ru.dplvv.finance.core;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Один снимок на все счета. У каждого перевода должна быть ровно одна зеркальная запись. */
public record Ledger(int version, List<Account> accounts) {
    private static final int VERSION = 1;

    private record Posting(String owner, Entry entry) {
        boolean mirrors(String otherOwner, Entry other) {
            return !owner.equals(otherOwner)
                    && entry.counterparty().equals(otherOwner)
                    && other.counterparty().equals(owner)
                    && entry.kind() != other.kind()
                    && entry.amount().equals(other.amount())
                    && entry.date().equals(other.date());
        }
    }

    public Ledger {
        if (version != VERSION) throw new IllegalArgumentException("Неподдерживаемая версия базы.");
        accounts = List.copyOf(Checks.required(accounts, "Счета"));
        Set<String> logins = new HashSet<>();
        Map<String, Posting> unmatched = new HashMap<>();
        Set<String> paired = new HashSet<>();
        for (Account account : accounts) {
            if (!logins.add(account.login())) {
                throw new IllegalArgumentException("Этот логин уже занят.");
            }
            for (Entry entry : account.wallet().entries()) {
                String id = entry.transferId();
                if (id == null) continue;
                if (paired.contains(id))
                    throw new IllegalArgumentException("Дублирование перевода.");
                Posting previous = unmatched.remove(id);
                if (previous == null) {
                    unmatched.put(id, new Posting(account.login(), entry));
                } else {
                    if (!previous.mirrors(account.login(), entry)) {
                        throw new IllegalArgumentException(
                                "Данные отправителя и получателя не совпадают.");
                    }
                    paired.add(id);
                }
            }
        }
        if (!unmatched.isEmpty())
            throw new IllegalArgumentException("Обнаружен незавершённый перевод.");
    }

    public static Ledger empty() {
        return new Ledger(VERSION, List.of());
    }

    Account find(String login) {
        return accounts.stream().filter(a -> a.login().equals(login)).findFirst().orElse(null);
    }

    Ledger add(Account account) {
        List<Account> updated = new ArrayList<>(accounts);
        updated.add(account);
        return new Ledger(version, updated);
    }

    Ledger replace(Account owner, Wallet wallet) {
        List<Account> updated = new ArrayList<>(accounts);
        updated.set(updated.indexOf(owner), owner.withWallet(wallet));
        return new Ledger(version, updated);
    }

    Ledger transfer(Account sender, String target, BigDecimal amount, LocalDate today) {
        String login = Checks.login(target);
        BigDecimal value = Checks.amount(amount);
        if (sender.login().equals(login))
            throw new IllegalArgumentException("Нельзя перевести деньги самому себе.");
        Account recipient = find(login);
        if (recipient == null) throw new IllegalArgumentException("Получатель не найден.");
        if (sender.wallet().balance().compareTo(value) < 0)
            throw new IllegalArgumentException("Недостаточно средств для перевода.");

        String id = UUID.randomUUID().toString();
        Entry outgoing =
                new Entry(Kind.EXPENSE, Entry.TRANSFERS, value, today.toString(), login, id);
        Entry incoming =
                new Entry(
                        Kind.INCOME, Entry.TRANSFERS, value, today.toString(), sender.login(), id);
        List<Account> updated = new ArrayList<>(accounts);
        updated.set(updated.indexOf(sender), sender.withWallet(sender.wallet().append(outgoing)));
        updated.set(
                updated.indexOf(recipient),
                recipient.withWallet(recipient.wallet().append(incoming)));
        return new Ledger(version, updated);
    }
}
