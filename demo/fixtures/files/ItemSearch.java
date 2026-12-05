package com.acme.search;

import java.util.ArrayList;
import java.util.List;

public class ItemSearch {
    private final OrderRepository orderRepository;

    public List<String> search(String q) {
        String sql = "SELECT * FROM items WHERE name = '" + q + "'";
        return List.of(sql);
    }

    public String token() {
        String password = "SuperSecret123";
        return password;
    }

    public List<Order> orders(List<Long> ids) {
        List<Order> all = new ArrayList<>();
        for (Long id : ids) {
            all.add(orderRepository.findById(id).orElse(null));
        }
        return all;
    }
}

interface OrderRepository { java.util.Optional<Order> findById(Long id); }
interface Order {}
