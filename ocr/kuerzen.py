"""Verkleinert die Modelle der Texterkennung, siehe README.md.

Aufruf: python kuerzen.py ORDNER-MIT-PP-OCRv6-MODELLEN ZIELORDNER
"""
import sys
from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

CHARS = set("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyzÄÖÜäöüßẞ"
            "ÀÁÂÃÅÆÇÈÉÊËÌÍÎÏÑÒÓÔÕØŒÙÚÛÝàáâãåæçèéêëìíîïñòóôõøœùúûýÿŠšŽžČčĆćĐđŁłŃńŚśŻżŹźĘęĄąŘřĚěŮůŐőŰűĞğİıŞş"
            "½¼¾⅓⅔⅛⅜⅝⅞°ºª²³%‰&+×*/\\|()[]{}<>=≈~#@§$€£.,:;!?¿¡'\"`´’‘‚“”„«»‹›-–—_•·…○●◦▪■□☐☑✓→")


def latin(model):
    """Lässt in der letzten Schicht nur die Spalten für CHARS stehen und gibt die Zeichen in ihrer Reihenfolge zurück."""
    listed = next(p.value for p in model.metadata_props if p.key == "character").splitlines()
    names = [""] + listed + [" "]  # 0 heißt „kein Zeichen“, am Ende steht das Leerzeichen.
    weights = {i.name: i for i in model.graph.initializer}
    source = {o: n for n in model.graph.node for o in n.output}
    node = source[[n for n in model.graph.node if n.op_type == "Softmax"][-1].input[0]]
    while node.op_type == "Identity":
        node = source[node.input[0]]
    bias = next(x for x in node.input if x in weights)
    matrix = next(x for x in source[next(x for x in node.input if x not in weights)].input if x in weights)
    w, b = numpy_helper.to_array(weights[matrix]), numpy_helper.to_array(weights[bias])
    assert w.shape[1] == len(b) == len(names), (w.shape, len(names))
    keep = [0] + [i for i, c in enumerate(names) if i and c in CHARS] + [len(names) - 1]
    weights[matrix].CopyFrom(numpy_helper.from_array(w[:, keep], matrix))
    weights[bias].CopyFrom(numpy_helper.from_array(b[keep], bias))
    for output in model.graph.output:
        if output.type.tensor_type.shape.dim:
            output.type.tensor_type.shape.dim[-1].dim_value = len(keep)
    return "".join(names[i] for i in keep[1:])


def half(model):
    """Speichert große Gewichte mit halber Genauigkeit; gerechnet wird weiter mit voller."""
    graph, casts = model.graph, []
    for i in graph.initializer:
        if i.data_type == TensorProto.FLOAT and np.prod(i.dims) > 256:
            values, name = numpy_helper.to_array(i).astype(np.float16), i.name
            assert np.isfinite(values).all(), name
            i.CopyFrom(numpy_helper.from_array(values, name + "_h"))
            casts.append(helper.make_node("Cast", [name + "_h"], [name], to=TensorProto.FLOAT))
    nodes = casts + list(graph.node)
    stored = {i.name for i in graph.initializer}
    inputs = [i for i in graph.input if i.name + "_h" not in stored]
    del graph.node[:], graph.input[:], graph.value_info[:], model.metadata_props[:]
    graph.node.extend(nodes)
    graph.input.extend(inputs)
    return model


source, target = map(Path, sys.argv[1:3])
reader = onnx.load(source / "PP-OCRv6_rec_small.onnx")
(target / "zeichen.txt").write_text(latin(reader), encoding="utf-8")
onnx.save(half(reader), target / "zeichen.onnx")
onnx.save(half(onnx.load(source / "PP-OCRv6_det_small.onnx")), target / "zeilen.onnx")
