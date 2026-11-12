#include <string>
#include <vector>
#include <list>
#include <iostream>

void bar() {}
void foo() {
    bar();
}

int main() {
    std::string str;
    std::vector<int> vec;
    std::vector<int> init_vec(4, 100);
    std::list<std::string> list{"one", "two", "three", "four"};
    foo();
    std::cout << "hello world" << std::endl;
    return 0;
}