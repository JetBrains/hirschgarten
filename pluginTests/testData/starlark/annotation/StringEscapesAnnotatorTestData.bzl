"valid: \a\b\f\n\r\t\v\\\'\" \0 \7 \77 \377 \1234"
b"valid: \377"
"line \
continuation"
"<error descr="Invalid escape sequence: \d. Use '\\' to insert '\'.">\d</error>+"
"<error descr="Invalid escape sequence: \x. Use '\\' to insert '\'.">\x</error>41 <error descr="Invalid escape sequence: \u. Use '\\' to insert '\'.">\u</error>0041 <error descr="Invalid escape sequence: \U. Use '\\' to insert '\'.">\U</error>00000041 <error descr="Invalid escape sequence: \N. Use '\\' to insert '\'.">\N</error>{DASH}"
'<error descr="Octal escape sequence out of range (maximum is \377)">\400</error>'
"""<error descr="Invalid escape sequence: \.. Use '\\' to insert '\'.">\.</error>"""
r"raw: \d \x41 \400 \""
rb"raw: \d"
