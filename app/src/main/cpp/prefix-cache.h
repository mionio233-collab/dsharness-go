#pragma once
#include <algorithm>
#include <cstddef>
#include <vector>

// Only committed decoded tokens are supplied as cached. Always leave one prompt
// token to decode for logits, including when the entire incoming prompt matches.
template<class Token>
size_t reusable_prefix(const std::vector<Token> & cached, const std::vector<Token> & incoming) {
    if (incoming.empty()) return 0;
    size_t shared = 0;
    while (shared < incoming.size() && shared < cached.size() && incoming[shared] == cached[shared]) ++shared;
    return std::min(shared, incoming.size() - 1);
}
