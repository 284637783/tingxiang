package com.offlinelisten.booktts.core.store

/**
 * 书架排序规则。
 *
 * 书架原来是按导入顺序排的（最新导入的在最前面）。但用户真正关心的
 * 往往是「我现在在听的那本」—— 它可能早就被新导入的书顶到了中间，
 * 每次回到书架都要翻半天。
 *
 * 所以定一条规则：**当前正在听的书永远排第一**，其余书的相对顺序一律不动
 * （还是导入顺序，新的在前），这样用户熟悉的位置不会乱。
 *
 * 写成纯函数是为了能直接写单元测试：排序这种事肉眼看不出错没错。
 *
 * @param books 书架原始顺序的书列表
 * @param currentBookId 当前正在听的书 id（空字符串表示没有）
 * @return 排好序的书列表
 */
fun orderShelf(books: List<Book>, currentBookId: String): List<Book> {
    // 没有当前书就别折腾，原样返回
    if (currentBookId.isBlank()) return books
    // 当前书可能已经从书架删掉了，这种情况下不要擅自改动顺序
    val current = books.firstOrNull { it.id == currentBookId } ?: return books
    // filter 天然保序，所以剩下的书还是原来的相对顺序
    return listOf(current) + books.filter { it.id != currentBookId }
}
