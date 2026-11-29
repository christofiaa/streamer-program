package ru.course;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;

final class Views {
    static String escape(Object value) {
        return value == null ? "—" : value.toString().replace("&","&amp;").replace("<","&lt;")
            .replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");
    }

    static String page(String title,Accounts.User user,String content) {
        String nav = "<a href='/'>Главная</a><a href='/register'>Регистрация</a>";
        if (user == null) nav += "<a href='/login'>Вход</a>";
        else {
            nav = "<a href='/'>Главная</a><a href='/profile'>Кабинет</a>";
            nav += form("/logout","Выйти","");
        }
        return """
            <!doctype html>
            <html lang="ru"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>%s · Партнёрские программы</title>
            <link rel="stylesheet" href="/style.css"></head>
            <body><header><nav aria-label="Основная навигация">%s</nav></header>
            <main><h1>%s</h1>%s</main></body></html>
            """.formatted(escape(title),nav,escape(title),content);
    }

    static String input(String name,String label,String type) {
        return "<label>"+escape(label)+"<input required name='"+escape(name)+"' type='"+type+"'></label>";
    }

    static String form(String path,String button,String fields) {
        return "<form method='post' action='"+path+"'>"+fields+"<button>"+escape(button)+"</button></form>";
    }

    static String registration() {
        return form("/register","Зарегистрироваться",input("логин","Логин","text")
            +input("пароль","Пароль (от 10 символов)","password")+input("канал","HTTPS-ссылка на канал","url"));
    }


}
