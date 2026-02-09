import JSGFParser
import DeterministicGenerator as det_gen
import re
import json
from pathlib import Path
import hashlib
import argparse

JSON_FILE = "../sync/cat.json"
AGGREGATE_FOLDER = "../sync"
CHECKSUM_FOLDER = "Checksums"

def AddToJsonAndGram(file):
    # Get all relevant info
    with file.open('r', encoding="utf-8") as f:
        grammar = JSGFParser.getGrammarObject(f)
        if (len(grammar.publicRules) < 1):
            print(f"[!] Error: la gramática {file.name} no tiene reglas públicas")
            return

        f.seek(0)
        for line in f:
            grammar_match =  re.search(r"grammar (.*?);", line)
            if grammar_match:
                grammar_name = grammar_match.group(1)

            category_match =  re.search(r"public <(.*?)>", line)
            if category_match:
                category = category_match.group(1)

                rules_match =  re.search(r"public <.*?> = (.*)", line)
                rules = rules_match.group(1) if rules_match else ""
                rules += "\n" + f.read() # Rest of file

                break

    if category == "rule":
        print("[!] Warning: está tratando de añadir como categoría una gramática agregada, revise que la ruta: AGGREGATE_FOLDER no esté dentro del directorio de categorías. Omitiendo")
        return

    # Expand all string matching the grammar
    det_gen.grammar = grammar
    rule = grammar.publicRules[0]
    all_strings = det_gen.processRHS(rule.rhs)

    # Write the results in the json cat file
    try:
        with open(JSON_FILE, "r", encoding="utf-8") as f:
            data = json.load(f)
    except FileNotFoundError:
        data = {}

    if grammar_name in data:
        data[grammar_name][category] = all_strings
    else:
        data[grammar_name] = {category : all_strings}

    with open(JSON_FILE, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=4, ensure_ascii=False)

    # Write the results in the aggregate .gram file

    rules = re.sub(r"<(.*?)>", f"<{category}_\\1>", rules) # Ensure rules dont overlap between categories

    aggregate_gram = Path(f"{AGGREGATE_FOLDER}/{grammar_name}.gram")

    if not aggregate_gram.exists():
        content = f"""#JSGF V1.0;
grammar {grammar_name};
public <rule> = <{category}>;

<{category}> = {rules}"""
        aggregate_gram.write_text(content, encoding="utf-8")
        return

    with aggregate_gram.open("r", encoding="utf-8") as f:
        lines = f.readlines()

    # Check if already on the public rule
    present_category_match =  re.search(f"public .*<{category}>.*", lines[2])

    if present_category_match:
        start = -1
        # Delimitate the section to substitute
        for index, line in enumerate(lines[3:]):
            specific_tag_match = re.search(f"^<{category}>.*", line)
            if specific_tag_match:
                start = index + 3

        if start == -1:
            print(f'[!] Error: la categoría <{category}> no puede ser añadida a partir del archivo "{file.name}" porque no se encuentra la implementación de la regla, pruebe a regenerar esa gramática: python {__file__} -grammar-rebuild {grammar_name}')
            return

        end = len(lines)

        for index, line in enumerate(lines[(start + 1):]):
            any_tag_match = re.search(r"^<[^_]*?>.*", line)
            if any_tag_match:
                end = index + start + 1

        lines[start:end] = f"<{category}> = {rules}\n"
    else:
        lines[2] = lines[2][:-2] + f" | <{category}>;\n"
        lines.append(f"\n<{category}> = " + rules + "\n")


    with aggregate_gram.open("w", encoding="utf-8") as f:
        f.writelines(lines)

def build():
    for item in Path(".").rglob("*.gram"):
        # Check if the file has changed since last time
        md5_file = Path(f"{CHECKSUM_FOLDER}/{str(item.resolve().relative_to(Path.cwd())).replace('\\', '-')[:-4]}md5")
        if  not md5_file.exists() or \
            md5_file.read_text() != hashlib.md5(item.read_text().encode()).hexdigest():
            md5_file.write_text(hashlib.md5(item.read_text().encode()).hexdigest())
            AddToJsonAndGram(item)


def rebuild(grammar):
    aggregate_to_remove = Path(f"{AGGREGATE_FOLDER}/{grammar}.gram")
    if aggregate_to_remove.exists():
        aggregate_to_remove.unlink()

    try:
        with open(JSON_FILE, "r", encoding="utf-8") as f:
            cat_dict = json.load(f)
    except FileNotFoundError:
        build()
        return

    if grammar not in cat_dict:
        build()
        return

    for cat_to_remove in cat_dict[grammar].keys():
        for file_to_remove in Path(f"{CHECKSUM_FOLDER}").rglob(f"*{cat_to_remove}*.md5"):
            file_to_remove.unlink()

    build()

def removeCat(file_path):
    cat_to_rem = Path(file_path)

    if not cat_to_rem.exists():
        print("[!] Error: tratando de eliminar un archivo inexistente.")
        return

    with cat_to_rem.open('r', encoding="utf-8") as f:
        for line in f:
            grammar_match =  re.search(r"grammar (.*?);", line)
            if grammar_match:
                grammar_name = grammar_match.group(1)

            category_match =  re.search(r"public <(.*?)>", line)
            if category_match:
                category = category_match.group(1)

    cat_to_rem.unlink()
    checksum = Path(f"{CHECKSUM_FOLDER}/{str(cat_to_rem.resolve().relative_to(Path.cwd())).replace('\\', '-')[:-4]}md5")
    if checksum.exists():
        checksum.unlink()

    try:
        with open(JSON_FILE, "r", encoding="utf-8") as f:
            cat_dict = json.load(f)
    except FileNotFoundError:
        return

    if grammar_name not in cat_dict:
        return

    cat_dict[grammar_name].pop(category)
    if len(cat_dict[grammar_name]) == 0:
        cat_dict.pop(grammar_name)

    with open(JSON_FILE, "w", encoding="utf-8") as f:
        json.dump(cat_dict, f, indent=4, ensure_ascii=False)

    rebuild(grammar_name)

def removeGram(grammar):
    aggregate_to_remove = Path(f"{AGGREGATE_FOLDER}/{grammar}.gram")
    if aggregate_to_remove.exists():
        aggregate_to_remove.unlink()

    try:
        with open(JSON_FILE, "r", encoding="utf-8") as f:
            cat_dict = json.load(f)
    except FileNotFoundError:
        return

    if grammar not in cat_dict:
        return

    for cat_to_remove in cat_dict[grammar].keys():
        for file_to_remove in Path(".").rglob(f"{cat_to_remove}.gram"):
            file_to_remove.unlink()
        for file_to_remove in Path(f"{CHECKSUM_FOLDER}").rglob(f"*{cat_to_remove}*.md5"):
            file_to_remove.unlink()

    cat_dict.pop(grammar)
    with open(JSON_FILE, "w", encoding="utf-8") as f:
        json.dump(cat_dict, f, indent=4, ensure_ascii=False)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(
        description="Herramienta de generación de gramáticas agregadas a partir de gramáticas de categorías, indexando todas las cadenas compatibles en un json para su posterior clasificación"
    )

    subparsers = parser.add_subparsers(dest="command")

    # build (default)
    subparsers.add_parser(
        "build",
        help="Agrega las categorías nuevas definidas en el directorio actual o actualiza las que hayan tenido cambios"
    )

    # rebuild grammar
    parser_rebuild = subparsers.add_parser(
        "rebuild",
        help="Reconstruye una gramática específica"
    )
    parser_rebuild.add_argument(
        "grammar",
        help="Nombre de la gramática a reconstruir"
    )

    # removeGram grammar
    parser_remove_gram = subparsers.add_parser(
        "removeGram",
        help="Elimina una gramática"
    )
    parser_remove_gram.add_argument(
        "grammar",
        help="Nombre de la gramática a eliminar"
    )

    # removeCat category
    parser_remove_cat = subparsers.add_parser(
        "removeCat",
        help="Elimina una categoría"
    )
    parser_remove_cat.add_argument(
        "category",
        help="Ruta al archivo que define la categorías"
    )

    args = parser.parse_args()

    if args.command is None or args.command == "build":
        build()
    elif args.command == "rebuild":
        rebuild(args.grammar)
    elif args.command == "removeGram":
        removeGram(args.grammar)
    elif args.command == "removeCat":
        removeCat(args.category)