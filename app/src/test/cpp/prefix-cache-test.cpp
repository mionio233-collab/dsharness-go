#include "../../main/cpp/prefix-cache.h"
#include <cassert>
#include <iostream>
int main() {
    using V = std::vector<int>;
    assert(reusable_prefix(V{}, V{}) == 0);
    assert(reusable_prefix(V{}, V{1,2}) == 0);
    assert(reusable_prefix(V{1,2,3}, V{1,2,3}) == 2); // exact hit still produces logits
    assert(reusable_prefix(V{1,2,3,4}, V{1,2}) == 1); // shortened/edit history
    assert(reusable_prefix(V{1,2,3}, V{1,2,9,4}) == 2);
    assert(reusable_prefix(V{1,2,3}, V{8,2,3}) == 0); // system/BOS change
    assert(reusable_prefix(V{1,2,3}, V{1,2,3,4,5}) == 3); // undecoded final token not cached
    assert(reusable_prefix(V{1}, V{1}) == 0);
    V full(4096, 7), next(4096, 7);
    assert(reusable_prefix(full, next) == 4095);
    std::cout << "9 prefix decision cases passed\n";
}
