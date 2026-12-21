package blinky.internal

import scala.meta._

private[internal] object PlaceholderLambda {
  private val operators = Set("+", "-", "*", "/", "&&", "||")

  def canPatch(term: Term): Boolean =
    term.collect { case p: Term.Placeholder => p }.isEmpty || supports(term)

  // Only rewrite a complete lambda body. A subexpression can contain just some of
  // its owner's parameters, or placeholders belonging to several different owners.
  private def supports(body: Term): Boolean = {
    def operand(term: Term): Boolean = term match {
      case _: Term.Placeholder | _: Lit => true
      case infix: Term.ApplyInfix       => supportedInfix(infix)
      case _                            => false
    }

    def supportedInfix(infix: Term.ApplyInfix): Boolean =
      (infix.targClause.values, infix.argClause.values) match {
        case (Nil, rhs :: Nil) =>
          operators(infix.op.value) && operand(infix.lhs) && operand(rhs)
        case _ => false
      }

    def nested(tree: Tree): Boolean = tree.parent.exists {
      case _: Term.AnonymousFunction => true
      case parent                    => nested(parent)
    }

    body.parent.exists {
      case owner: Term.AnonymousFunction if !nested(owner) =>
        val safeContext = owner.parent.exists {
          case _: Defn.Val | _: Defn.Def => true
          case args: Term.ArgClause      => args.parent.exists(_.isInstanceOf[Term.Apply])
          case _                         => false
        }
        safeContext && (body match {
          case op: Term.ApplyInfix                                 => supportedInfix(op)
          case Term.ApplyUnary(Term.Name("!"), Term.Placeholder()) => true
          case Term.Select(Term.Placeholder(), Term.Name("trim"))  => true
          case _                                                   => false
        })
      case _ => false
    }
  }

  // Use the same lambda for the instrumented source and each standalone report diff.
  def render(original: Term, replacement: Term, needsParens: Boolean): String =
    syntaxParens(if (supports(original)) wrap(original, replacement) else replacement, needsParens)

  // Bind by original source position, even when a mutant drops or duplicates an
  // operand. The restricted bodies above contain no free variable references.
  private def wrap(original: Term, replacement: Term): Term = {
    val positions = original.collect { case p: Term.Placeholder => p.pos.start }.sorted
    val names = positions.indices.map(i => Term.Name(s"blinkyArg${i + 1}")).toList
    val bindings = positions.zip(names).toMap
    val params = names.map(name => Term.Param(Nil, name, None, None))
    val body = replacement
      .transform { case p: Term.Placeholder =>
        bindings(p.pos.start)
      }
      .asInstanceOf[Term]
    Term.Function(Term.ParamClause(params), body)
  }
}
